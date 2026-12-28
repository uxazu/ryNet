use std::{io::Read, net::IpAddr};

use anyhow::{Context, Result, bail, ensure};

pub enum Set {
    Domains(String),
    Cidrs(Vec<(IpAddr, u8)>),
}

struct Reader<'a>(&'a [u8]);

impl Reader<'_> {
    fn take(&mut self, n: usize) -> Result<&[u8]> {
        ensure!(self.0.len() >= n, "truncated mrs");
        let (a, b) = self.0.split_at(n);
        self.0 = b;
        Ok(a)
    }
    fn i64(&mut self) -> Result<i64> {
        Ok(i64::from_be_bytes(self.take(8)?.try_into()?))
    }
    fn len(&mut self) -> Result<usize> {
        let n = self.i64()?;
        ensure!(n >= 0 && (n as u64) < (1 << 32), "bad mrs length");
        Ok(n as usize)
    }
    fn words(&mut self) -> Result<Vec<u64>> {
        let n = self.len()?;
        let raw = self.take(n.checked_mul(8).context("bad mrs length")?)?;
        Ok(raw.chunks_exact(8).map(|c| u64::from_be_bytes(c.try_into().unwrap())).collect())
    }
}

pub fn parse(data: &[u8]) -> Result<Set> {
    let mut raw = Vec::new();
    ruzstd::decoding::StreamingDecoder::new(data)
        .map_err(|e| anyhow::anyhow!("mrs zstd: {e}"))?
        .take(256 << 20)
        .read_to_end(&mut raw)
        .context("mrs zstd")?;
    let mut r = Reader(&raw);
    ensure!(r.take(4)? == b"MRS\x01", "not an mrs file");
    let behavior = r.take(1)?[0];
    let _count = r.i64()?;
    let extra = r.len()?;
    r.take(extra)?;
    ensure!(r.take(1)?[0] == 1, "unsupported mrs version");
    match behavior {
        0 => domains(&mut r).map(Set::Domains),
        1 => cidrs(&mut r).map(Set::Cidrs),
        b => bail!("unsupported mrs behavior {b}"),
    }
}

fn bit(words: &[u64], i: usize) -> bool {
    words.get(i >> 6).is_some_and(|w| w >> (i & 63) & 1 == 1)
}

fn children(bitmap: &[u64], pos: &mut usize, node: usize, n: usize) -> Result<std::ops::Range<usize>> {
    let first = *pos - node + 1;
    while !bit(bitmap, *pos) {
        ensure!(*pos < bitmap.len() * 64 && *pos - node < n, "mrs labels");
        *pos += 1;
    }
    let end = *pos - node + 1;
    *pos += 1;
    Ok(first..end)
}

fn domains(r: &mut Reader<'_>) -> Result<String> {
    let leaves = r.words()?;
    let bitmap = r.words()?;
    let n = r.len()?;
    let labels = r.take(n)?;
    let mut cursors = Vec::new();
    let (mut pos, mut end) = (0, 1);
    let mut node = 0;
    while node < end {
        ensure!(cursors.len() <= 512, "mrs domain too long");
        cursors.push(pos);
        let limit = end;
        while node < limit {
            end = children(&bitmap, &mut pos, node, n)?.end;
            node += 1;
        }
    }
    ensure!(node == n + 1, "unreachable mrs labels");

    struct Frame {
        kids: std::ops::Range<usize>,
        leaf: bool,
        covered: bool,
    }
    let mut stack = Vec::<Frame>::new();
    let mut key = Vec::new();
    let mut out = String::new();
    let mut next = Some(0);
    loop {
        if let Some(k) = next {
            let depth = key.len();
            let kids = children(&bitmap, &mut cursors[depth], k, n)?;
            let leaf = bit(&leaves, k);
            if leaf && key.ends_with(b".+") {
                stack[depth - 2].covered = true;
            }
            stack.push(Frame { kids, leaf, covered: false });
        }
        let Some(top) = stack.last_mut() else { break };
        next = top.kids.next();
        if let Some(k) = next {
            key.push(labels[k - 1]);
            continue;
        }
        if top.leaf && !top.covered {
            if let Ok(s) = std::str::from_utf8(&key) {
                if let Some(name) = crate::idna::to_ascii(&s.chars().rev().collect::<String>()) {
                    out.push_str(&name);
                    out.push('\n');
                }
            }
        }
        stack.pop();
        key.pop();
    }
    Ok(out)
}

fn cidrs(r: &mut Reader<'_>) -> Result<Vec<(IpAddr, u8)>> {
    let n = r.len()?;
    let mut out = Vec::new();
    for _ in 0..n {
        let from = addr(r.take(16)?);
        let to = addr(r.take(16)?);
        match (from, to) {
            (IpAddr::V4(a), IpAddr::V4(b)) => {
                range(u32::from(a) as u128, u32::from(b) as u128, 32, &mut out, |x| IpAddr::V4((x as u32).into()))
            }
            (IpAddr::V6(a), IpAddr::V6(b)) => range(u128::from(a), u128::from(b), 128, &mut out, |x| IpAddr::V6(x.into())),
            _ => bail!("mixed mrs range"),
        }
    }
    Ok(out)
}

fn addr(b: &[u8]) -> IpAddr {
    let v6 = std::net::Ipv6Addr::from(<[u8; 16]>::try_from(b).unwrap());
    v6.to_ipv4_mapped().map_or(IpAddr::V6(v6), IpAddr::V4)
}

fn range(mut a: u128, b: u128, bits: u32, out: &mut Vec<(IpAddr, u8)>, ip: impl Fn(u128) -> IpAddr) {
    while a <= b {
        let mut len = if a == 0 { bits } else { a.trailing_zeros().min(bits) };
        while len > 0 && (len >= 128 || a.saturating_add((1u128 << len) - 1) > b) {
            len -= 1;
        }
        out.push((ip(a), (bits - len) as u8));
        let size = if len >= 128 { break } else { 1u128 << len };
        match a.checked_add(size) {
            Some(n) => a = n,
            None => break,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ranges_split_into_minimal_prefixes() {
        let mut out = Vec::new();
        range(0x0a000001, 0x0a000006, 32, &mut out, |x| IpAddr::V4((x as u32).into()));
        let s: Vec<_> = out.iter().map(|(ip, l)| format!("{ip}/{l}")).collect();
        assert_eq!(s, ["10.0.0.1/32", "10.0.0.2/31", "10.0.0.4/31", "10.0.0.6/32"]);
        out.clear();
        range(0, u32::MAX as u128, 32, &mut out, |x| IpAddr::V4((x as u32).into()));
        assert_eq!(out, [("0.0.0.0".parse().unwrap(), 0)]);
    }

    #[test]
    fn decodes_published_sets() {
        let Set::Domains(d) = parse(include_bytes!("../testdata/cdn77.mrs")).unwrap() else { panic!() };
        let mut d: Vec<_> = d.lines().collect();
        d.sort();
        assert_eq!(d, ["+.cdn77.com", "+.cdn77.org"]);

        let Set::Cidrs(c) = parse(include_bytes!("../testdata/discord-voice-ip-list.mrs")).unwrap() else { panic!() };
        assert_eq!(c.len(), 43);
        assert_eq!(c[0], ("35.213.129.2".parse().unwrap(), 32));
        assert_eq!(c[2], ("35.213.130.216".parse().unwrap(), 31));
    }

    #[test]
    fn rejects_incomplete_bitmap() {
        let mut pos = 0;
        assert!(children(&[0], &mut pos, 0, 5).is_err());
        assert!(children(&[], &mut 0, 0, 0).is_err());
    }

    #[test]
    fn rejects_garbage() {
        assert!(parse(b"MRS\x01").is_err());
        assert!(parse(&[0x28, 0xb5, 0x2f, 0xfd, 0, 0, 0]).is_err());
    }
}
