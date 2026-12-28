use std::{
    io::Read,
    path::{Path, PathBuf},
    time::{Duration, SystemTime},
};

use anyhow::{Context, Result, ensure};

const LIMIT: u64 = 64 << 20;

pub fn file_name(kind: &str, name: &str) -> String {
    let safe: String = name.chars().map(|c| if c.is_ascii_alphanumeric() || "-_.".contains(c) { c } else { '_' }).take(48).collect();
    format!("{kind}/{safe}-{}", &rv_rules::mihomo::rule_set_key(name)[8..16])
}

pub fn path(cache: &Path, kind: &str, name: &str) -> PathBuf {
    cache.join(file_name(kind, name))
}

pub fn load(cache: &Path, kind: &str, name: &str) -> Option<(Vec<u8>, SystemTime)> {
    let p = path(cache, kind, name);
    let data = std::fs::read(&p).ok()?;
    let at = std::fs::metadata(&p).and_then(|m| m.modified()).unwrap_or(SystemTime::UNIX_EPOCH);
    Some((data, at))
}

pub fn age(cache: &Path, kind: &str, name: &str) -> Option<Duration> {
    let at = std::fs::metadata(path(cache, kind, name)).and_then(|m| m.modified()).ok()?;
    Some(SystemTime::now().duration_since(at).unwrap_or_default())
}

pub fn store(cache: &Path, kind: &str, name: &str, data: &[u8]) -> Result<()> {
    let p = path(cache, kind, name);
    let dir = p.parent().context("cache path")?;
    std::fs::create_dir_all(dir).with_context(|| format!("create {}", dir.display()))?;
    let tmp = p.with_extension("tmp");
    std::fs::write(&tmp, data).with_context(|| format!("write {}", tmp.display()))?;
    std::fs::rename(&tmp, &p).with_context(|| format!("rename {}", p.display()))?;
    Ok(())
}

pub fn touch(cache: &Path, kind: &str, name: &str) {
    let p = path(cache, kind, name);
    if let Ok(f) = std::fs::File::options().append(true).open(&p) {
        let _ = f.set_modified(SystemTime::now());
    }
}

pub struct Got {
    pub body: Vec<u8>,
}

pub fn download(url: &str, agent: &str, headers: &[(String, String)], timeout: Duration) -> Result<Got> {
    download_via(url, agent, headers, timeout, None)
}

pub fn download_via(url: &str, agent: &str, headers: &[(String, String)], timeout: Duration, via: Option<&str>) -> Result<Got> {
    let proxy = via.map(ureq::Proxy::new).transpose().map_err(|e| anyhow::anyhow!("proxy: {e}"))?;
    let a: ureq::Agent = ureq::Agent::config_builder()
        .http_status_as_error(false)
        .timeout_global(Some(timeout))
        .ip_family(ureq::config::IpFamily::Ipv4Only)
        .proxy(proxy)
        .build()
        .into();
    let mut req = a.get(url).header("User-Agent", agent);
    for (k, v) in headers {
        req = req.header(k.as_str(), v.as_str());
    }
    let mut resp = req.call().map_err(|e| anyhow::anyhow!("{}: {e}", redact(url)))?;
    let status = resp.status().as_u16();
    ensure!((200..300).contains(&status), "{}: HTTP {status}", redact(url));
    let mut body = Vec::new();
    resp.body_mut().as_reader().take(LIMIT + 1).read_to_end(&mut body).with_context(|| redact(url))?;
    ensure!((body.len() as u64) <= LIMIT, "{}: larger than 64 MiB", redact(url));
    Ok(Got { body })
}

pub fn redact(url: &str) -> String {
    let rest = url.split_once("://").map_or(url, |(_, r)| r);
    let host = rest.split(['/', '?', '#']).next().unwrap_or("");
    let host = host.rsplit_once('@').map_or(host, |(_, h)| h);
    format!("{}//{host}/…", url.split_once("://").map_or("", |(s, _)| s).to_string() + ":")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cache_roundtrip_and_redaction() {
        let dir = std::env::temp_dir().join(format!("rynet-cache-{}", std::process::id()));
        store(&dir, "subs", "my sub", b"one").unwrap();
        store(&dir, "subs", "my sub", b"two").unwrap();
        assert_eq!(load(&dir, "subs", "my sub").unwrap().0, b"two");
        assert!(age(&dir, "subs", "my sub").unwrap() < Duration::from_secs(5));
        assert_ne!(file_name("subs", "a/b"), file_name("subs", "a_b"));
        let _ = std::fs::remove_dir_all(&dir);
        assert_eq!(redact("https://user:pw@sub.example.ru/abc/TOKEN?x=1"), "https://sub.example.ru/…");
    }
}
