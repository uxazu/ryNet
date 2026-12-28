use std::time::Duration;

use serde_json::Value;

use crate::endpoints;
use crate::platform;
use crate::re;
use crate::util::*;

fn agent(secs: u64, proxy: Option<i64>) -> ureq::Agent {
    static CRYPTO: std::sync::Once = std::sync::Once::new();
    CRYPTO.call_once(|| {
        let _ = rustls::crypto::ring::default_provider().install_default();
    });
    ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_secs(secs)))
        .timeout_connect(Some(Duration::from_secs(15)))
        .http_status_as_error(false)
        .user_agent(platform::agent())
        .proxy(proxy.and_then(|p| ureq::Proxy::new(&format!("http://127.0.0.1:{p}")).ok()))
        .build()
        .into()
}

pub fn get(url: &str, limit: u64, secs: u64, proxy: Option<i64>) -> Option<Vec<u8>> {
    let mut r = agent(secs, proxy).get(url).header("Accept", "application/json, text/plain").call().ok()?;
    if r.status().as_u16() != 200 {
        return None;
    }
    r.body_mut().with_config().limit(limit).read_to_vec().ok()
}

pub fn through_vpn<T>(proxy: Option<i64>, ask: impl Fn(Option<i64>) -> Option<T>) -> Option<T> {
    proxy.and_then(|p| ask(Some(p))).or_else(|| ask(None))
}

pub fn save(url: &str, to: &std::path::Path, limit: u64, proxy: Option<i64>, progress: impl Fn(i32)) -> Result<(), String> {
    use std::io::{Read, Write};
    let offline = |_| t("проверьте интернет", "check the internet");
    let big = || t("файл слишком большой", "the file is too large");
    let mut r = agent(1800, proxy).get(url).call().map_err(offline)?;
    let code = r.status().as_u16();
    if code != 200 {
        return Err(t("сайт ответил %1", "the site returned %1").replace("%1", &code.to_string()));
    }
    let total = r.body().content_length().unwrap_or(0);
    if total > limit {
        return Err(big());
    }
    let mut out = std::fs::File::create(to).map_err(|e| e.to_string())?;
    let mut from = r.body_mut().as_reader();
    let (mut buf, mut done, mut told) = (vec![0u8; 64 << 10], 0u64, 0);
    loop {
        let n = from.read(&mut buf).map_err(|e| offline(ureq::Error::from(e)))?;
        if n == 0 {
            break;
        }
        out.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        done += n as u64;
        if done > limit {
            return Err(big());
        }
        let at = (done * 100).checked_div(total).unwrap_or(0) as i32;
        if at != told {
            told = at;
            progress(at);
        }
    }
    out.sync_all().map_err(|e| e.to_string())
}

pub fn post(url: &str, headers: &[(&str, &str)], body: &[u8], secs: u64, proxy: Option<i64>) -> Option<u16> {
    let mut q = agent(secs, proxy).post(url);
    for (k, v) in headers {
        q = q.header(*k, *v);
    }
    q.send(body).ok().map(|r| r.status().as_u16())
}

pub fn parse_ip(body: &[u8]) -> Option<(String, String)> {
    let text = String::from_utf8_lossy(&body[..body.len().min(16 << 10)]);
    let text = text.trim();
    let ip = |s: &str| s.parse::<std::net::IpAddr>().is_ok();
    if !text.starts_with('{') {
        return ip(text).then(|| (text.to_string(), String::new()));
    }
    let o = parse_object(text)?;
    if o.get("success").and_then(Value::as_bool) == Some(false) {
        return None;
    }
    let first = |keys: &[&str], ok: &dyn Fn(&str) -> bool| keys.iter().map(|k| str_of(&o, k).trim().to_string()).find(|v| ok(v));
    let found = first(&["ip", "query", "address", "origin", "ipAddress", "ip_addr"], &ip)?;
    let country = first(&["country_code", "countryCode", "country"], &|v| re!("^[A-Za-z]{2}$").is_match(v));
    Some((found, country.unwrap_or_default().to_uppercase()))
}

fn check_url(url: &str) -> &str {
    if url.is_empty() { endpoints::IP_CHECK } else { url }
}

pub fn check_hosts(url: &str) -> Vec<String> {
    let host = |u: &str| {
        let rest = u.split_once("://").map_or(u, |x| x.1);
        let host = rest.split(['/', '?', '#']).next()?.rsplit('@').next()?;
        let host = host.rsplit_once(':').filter(|x| x.1.bytes().all(|b| b.is_ascii_digit())).map_or(host, |x| x.0);
        (host.contains('.') && host.parse::<std::net::IpAddr>().is_err()).then(|| host.to_ascii_lowercase())
    };
    [check_url(url), endpoints::IP_TRACE].into_iter().filter_map(host).collect()
}

#[cfg(test)]
#[test]
fn check_hosts_are_names_only() {
    assert_eq!(check_hosts(""), ["ipwho.is", "one.one.one.one"]);
    assert_eq!(check_hosts("https://user@IP.example.com:8443/x?y=1"), ["ip.example.com", "one.one.one.one"]);
    assert_eq!(check_hosts("http://1.2.3.4/"), ["one.one.one.one"]);
}

pub fn exit_ip(url: &str, proxy: Option<i64>) -> Option<(String, String)> {
    let url = check_url(url);
    if let Some(got) = get(url, 16 << 10, 8, proxy).and_then(|b| parse_ip(&b)) {
        return Some(got);
    }
    let body = get(endpoints::IP_TRACE, 16 << 10, 8, proxy)?;
    let text = String::from_utf8_lossy(&body);
    let line = |k: &str| text.lines().find_map(|l| l.strip_prefix(k)).unwrap_or_default().trim().to_string();
    let (ip, loc) = (line("ip="), line("loc="));
    (!ip.is_empty()).then(|| (ip, if loc == "XX" { String::new() } else { loc }))
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Medium {
    #[default]
    Unknown,
    Ethernet,
    Wifi,
    Mobile,
}

impl Medium {
    pub fn name(self) -> String {
        match self {
            Medium::Unknown => String::new(),
            Medium::Ethernet => "Ethernet".into(),
            Medium::Wifi => "Wi-Fi".into(),
            Medium::Mobile => t("мобильная", "mobile"),
        }
    }
}

#[cfg(target_os = "linux")]
mod sys {
    use super::Medium;
    use rv_dbus::Bus;
    use std::net::Ipv4Addr;
    use std::path::Path;

    fn medium_of(iface: &str) -> Medium {
        let dir = Path::new("/sys/class/net").join(iface);
        if dir.join("wireless").exists() || dir.join("phy80211").exists() {
            return Medium::Wifi;
        }
        if iface.starts_with("ww") || std::fs::read_to_string(dir.join("uevent")).unwrap_or_default().contains("DEVTYPE=wwan") {
            return Medium::Mobile;
        }
        if dir.join("device").exists() { Medium::Ethernet } else { Medium::Unknown }
    }

    pub fn current() -> (String, Medium) {
        let table = std::fs::read_to_string("/proc/net/route").unwrap_or_default();
        let best = table
            .lines()
            .skip(1)
            .map(|l| l.split_whitespace().collect::<Vec<_>>())
            .filter(|f| f.len() > 6 && f[1] == "00000000" && !f[0].starts_with("rynet"))
            .min_by_key(|f| f[6].parse::<u32>().unwrap_or(u32::MAX));
        best.map_or_else(Default::default, |f| (f[0].to_string(), medium_of(f[0])))
    }

    pub fn metered() -> bool {
        use rv_dbus::V;
        let nm = "org.freedesktop.NetworkManager";
        let ask = [V::str(nm), V::str("Metered")];
        let got = Bus::system()
            .and_then(|mut b| b.call(nm, "/org/freedesktop/NetworkManager", "org.freedesktop.DBus.Properties", "Get", &ask, 2000));
        matches!(got.and_then(|v| v.first()?.number()), Some(1.0 | 3.0))
    }

    pub fn lan_ip() -> String {
        let mut best = (0, String::new());
        unsafe {
            let mut list: *mut libc::ifaddrs = std::ptr::null_mut();
            if libc::getifaddrs(&mut list) != 0 {
                return String::new();
            }
            let mut at = list;
            while let Some(a) = at.as_ref() {
                at = a.ifa_next;
                let bad = (libc::IFF_LOOPBACK | libc::IFF_POINTOPOINT) as u32;
                if a.ifa_addr.is_null()
                    || (*a.ifa_addr).sa_family as i32 != libc::AF_INET
                    || a.ifa_flags & bad != 0
                    || a.ifa_flags & libc::IFF_RUNNING as u32 == 0
                {
                    continue;
                }
                let name = std::ffi::CStr::from_ptr(a.ifa_name).to_string_lossy();
                let ip = Ipv4Addr::from(u32::from_be((*a.ifa_addr.cast::<libc::sockaddr_in>()).sin_addr.s_addr));
                if name.starts_with("rynet") || !ip.is_private() || Path::new("/sys/devices/virtual/net").join(&*name).exists() {
                    continue;
                }
                let rank = if matches!(medium_of(&name), Medium::Wifi | Medium::Ethernet) { 2 } else { 1 };
                if rank >= best.0 {
                    best = (rank, ip.to_string());
                }
            }
            libc::freeifaddrs(list);
        }
        best.1
    }

    pub fn watch(changed: impl Fn() + Send + Clone + 'static) {
        let woke = changed.clone();
        std::thread::spawn(move || {
            let Some(mut bus) = Bus::system() else { return };
            if !bus.listen("type='signal',interface='org.freedesktop.login1.Manager',member='PrepareForSleep'") {
                return;
            }
            while let Some(m) = bus.next_signal() {
                if m.member == "PrepareForSleep" && m.body.first() == Some(&rv_dbus::V::Bool(false)) {
                    woke();
                }
            }
        });
        std::thread::spawn(move || unsafe {
            let fd = libc::socket(libc::AF_NETLINK, libc::SOCK_RAW | libc::SOCK_CLOEXEC, libc::NETLINK_ROUTE);
            if fd < 0 {
                return;
            }
            let mut a: libc::sockaddr_nl = std::mem::zeroed();
            a.nl_family = libc::AF_NETLINK as u16;
            a.nl_groups = (libc::RTMGRP_LINK | libc::RTMGRP_IPV4_ROUTE) as u32;
            if libc::bind(fd, (&raw const a).cast(), size_of_val(&a) as u32) != 0 {
                libc::close(fd);
                return;
            }
            let mut last = current();
            let mut b = [0u8; 16384];
            loop {
                if libc::recv(fd, b.as_mut_ptr().cast(), b.len(), 0) < 0 {
                    match *libc::__errno_location() {
                        libc::EINTR => continue,
                        libc::ENOBUFS => {}
                        _ => break,
                    }
                }
                std::thread::sleep(std::time::Duration::from_millis(400));
                while libc::recv(fd, b.as_mut_ptr().cast(), b.len(), libc::MSG_DONTWAIT) > 0 {}
                let now = current();
                if now != last {
                    if !now.0.is_empty() {
                        changed();
                    }
                    last = now;
                }
            }
            libc::close(fd);
        });
    }
}

#[cfg(windows)]
mod sys {
    use super::Medium;
    use std::ffi::c_void;
    use std::net::Ipv4Addr;
    use std::sync::{Mutex, OnceLock};
    use windows_sys::Win32::Foundation::HANDLE;
    use windows_sys::Win32::NetworkManagement::IpHelper::*;
    use windows_sys::Win32::Networking::WinSock::{AF_INET, AF_UNSPEC, SOCKADDR_IN};

    fn medium_of(kind: u32) -> Medium {
        match kind {
            6 => Medium::Ethernet,
            71 => Medium::Wifi,
            243 | 244 => Medium::Mobile,
            _ => Medium::Unknown,
        }
    }

    fn adapters() -> Vec<(String, Medium, bool, Vec<Ipv4Addr>, u32)> {
        let mut out = Vec::new();
        let mut len = 32u32 << 10;
        let mut b = vec![0u64; len as usize / 8];
        unsafe {
            let mut r = GetAdaptersAddresses(AF_INET as u32, GAA_FLAG_INCLUDE_GATEWAYS, std::ptr::null(), b.as_mut_ptr().cast(), &mut len);
            if r == 111 {
                b = vec![0u64; len as usize / 8 + 1];
                r = GetAdaptersAddresses(AF_INET as u32, GAA_FLAG_INCLUDE_GATEWAYS, std::ptr::null(), b.as_mut_ptr().cast(), &mut len);
            }
            if r != 0 {
                return out;
            }
            let mut at: *const IP_ADAPTER_ADDRESSES_LH = b.as_ptr().cast();
            while let Some(a) = at.as_ref() {
                at = a.Next;
                if a.OperStatus != 1 || a.IfType == 24 || a.IfType == 131 {
                    continue;
                }
                let mut ips = Vec::new();
                let mut u = a.FirstUnicastAddress;
                while let Some(x) = u.as_ref() {
                    u = x.Next;
                    if let Some(s) = x.Address.lpSockaddr.cast::<SOCKADDR_IN>().as_ref() {
                        ips.push(Ipv4Addr::from(u32::from_be(s.sin_addr.S_un.S_addr)));
                    }
                }
                let mut n = 0;
                while *a.FriendlyName.add(n) != 0 {
                    n += 1;
                }
                let name = String::from_utf16_lossy(std::slice::from_raw_parts(a.FriendlyName, n));
                out.push((name, medium_of(a.IfType), !a.FirstGatewayAddress.is_null(), ips, a.Ipv4Metric));
            }
        }
        out.retain(|a| !a.0.to_lowercase().starts_with("rynet"));
        out
    }

    pub fn current() -> (String, Medium) {
        adapters().into_iter().filter(|a| a.2).min_by_key(|a| a.4).map(|a| (a.0, a.1)).unwrap_or_default()
    }

    pub fn metered() -> bool {
        let mut h = unsafe { std::mem::zeroed() };
        unsafe { GetNetworkConnectivityHint(&mut h) == 0 && matches!(h.ConnectivityCost, 2 | 3) }
    }

    pub fn lan_ip() -> String {
        let mut best = (0, String::new());
        for (_, medium, gate, ips, _) in adapters() {
            for ip in ips.iter().filter(|ip| ip.is_private()) {
                let rank = gate as i32 * 2 + (medium != Medium::Unknown) as i32 + 1;
                if rank > best.0 {
                    best = (rank, ip.to_string());
                }
            }
        }
        best.1
    }

    static TOLD: OnceLock<Mutex<std::sync::mpsc::Sender<()>>> = OnceLock::new();

    unsafe extern "system" fn on_change(_: *const c_void, _: *const MIB_IPINTERFACE_ROW, _: i32) {
        if let Some(Ok(tx)) = TOLD.get().map(|t| t.lock()) {
            let _ = tx.send(());
        }
    }

    pub fn watch(changed: impl Fn() + Send + Clone + 'static) {
        let (tx, rx) = std::sync::mpsc::channel();
        if TOLD.set(Mutex::new(tx)).is_err() {
            return;
        }
        let mut h: HANDLE = std::ptr::null_mut();
        unsafe { NotifyIpInterfaceChange(AF_UNSPEC, Some(on_change), std::ptr::null(), false, &mut h) };
        std::thread::spawn(move || {
            let mut last = current();
            while rx.recv().is_ok() {
                std::thread::sleep(std::time::Duration::from_millis(400));
                while rx.try_recv().is_ok() {}
                let now = current();
                if now != last {
                    if !now.0.is_empty() {
                        changed();
                    }
                    last = now;
                }
            }
        });
    }
}

#[cfg(target_os = "macos")]
mod sys {
    use super::Medium;

    pub fn current() -> (String, Medium) {
        Default::default()
    }

    pub fn metered() -> bool {
        false
    }

    pub fn lan_ip() -> String {
        ["en0", "en1"].iter().find_map(|i| crate::platform::out("ipconfig", &["getifaddr", i])).unwrap_or_default()
    }

    pub fn watch(_: impl Fn() + Send + Clone + 'static) {}
}

pub use sys::{current, lan_ip, metered, watch};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn asks_past_the_vpn_only_when_it_fails() {
        let asked = std::cell::RefCell::new(Vec::new());
        let ask = |works: bool| {
            let asked = &asked;
            move |p: Option<i64>| {
                asked.borrow_mut().push(p);
                (works || p.is_none()).then_some(1)
            }
        };
        assert_eq!(through_vpn(Some(10808), ask(true)), Some(1));
        assert_eq!(asked.take(), [Some(10808)]);
        assert_eq!(through_vpn(Some(10808), ask(false)), Some(1));
        assert_eq!(asked.take(), [Some(10808), None]);
        assert_eq!(through_vpn(None, ask(false)), Some(1));
        assert_eq!(asked.take(), [None]);
    }

    #[test]
    fn saves_a_file() {
        use std::io::{Read, Write};
        let hub = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", hub.local_addr().unwrap());
        std::thread::spawn(move || {
            for s in hub.incoming().flatten() {
                let (mut s, mut buf) = (s, [0u8; 2048]);
                let n = s.read(&mut buf).unwrap_or(0);
                let head = if buf[..n].starts_with(b"GET /gone") { "404 Not Found" } else { "200 OK" };
                let _ = write!(s, "HTTP/1.1 {head}\r\nContent-Length: 200000\r\nConnection: close\r\n\r\n");
                let _ = s.write_all(&vec![7u8; 200_000]);
            }
        });
        let to = std::env::temp_dir().join(format!("rynet-save-{}", std::process::id()));
        let told = std::cell::RefCell::new(Vec::new());
        assert_eq!(save(&format!("{base}/a"), &to, 1 << 20, None, |at| told.borrow_mut().push(at)), Ok(()));
        assert_eq!(std::fs::read(&to).unwrap(), vec![7u8; 200_000]);
        assert_eq!(told.borrow().last(), Some(&100));
        assert!(told.borrow().is_sorted());
        assert!(save(&format!("{base}/a"), &to, 1000, None, |_| {}).is_err());
        assert!(save(&format!("{base}/gone"), &to, 1 << 20, None, |_| {}).unwrap_err().contains("404"));
        let _ = std::fs::remove_file(&to);
    }
}
