use std::{
    fs,
    io::Write,
    net::IpAddr,
    os::unix::fs::OpenOptionsExt,
    path::{Path, PathBuf},
};

use anyhow::{Context, Result, ensure};
use serde_json::{Value, json};

pub const SHORTEST: usize = 8;

pub fn put(dest: &Path, text: &str) -> std::io::Result<()> {
    let tmp = dest.with_extension("tmp");
    let _ = fs::remove_file(&tmp);
    let mut file = fs::OpenOptions::new().write(true).create_new(true).mode(0o600).open(&tmp)?;
    let result = file.write_all(text.as_bytes()).and_then(|_| file.sync_all()).and_then(|_| fs::rename(&tmp, dest));
    if result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    result
}

pub fn check(password: &str) -> Result<()> {
    ensure!(password.chars().count() >= SHORTEST, "the password needs at least {SHORTEST} characters");
    ensure!(
        password.chars().all(|c| !c.is_control()) && password.trim() == password,
        "the password has spaces at the ends or control characters"
    );
    Ok(())
}

pub fn same(a: &str, b: &str) -> bool {
    a.len() == b.len() && a.bytes().zip(b.bytes()).fold(0, |d, (a, b)| d | (a ^ b)) == 0
}

pub fn with_password(text: &str, password: &str) -> Result<String> {
    check(password)?;
    let mut v: Value = serde_json::from_str(text).context("config is not JSON")?;
    ensure!(v.get("api").is_some_and(Value::is_object), "the config has no api section");
    v["api"]["secret"] = json!(password);
    Ok(serde_json::to_string_pretty(&v)?)
}

fn fresh(cache: &Path, local_dns: Option<&str>) -> Value {
    let yandex = json!(["77.88.8.8", "77.88.8.1"]);
    let mut policy = json!({"+.ru": yandex, "+.su": yandex, "+.xn--p1ai": yandex});
    if let Some(dns) = local_dns {
        policy["+.lan"] = json!([dns]);
    }
    json!({
        "subscriptions": {},
        "groups": [],
        "rules": ["MATCH,DIRECT"],
        "dns": {
            "nameserver": ["https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query", "https://77.88.8.8/dns-query"],
            "policy": policy,
            "fakeIpFilter": ["+.lan", "+.local", "+.home.arpa", "+.msftconnecttest.com", "+.msftncsi.com", "+.pool.ntp.org"],
            "fakeIpRange": "198.18.0.0/16",
        },
        "api": {"listen": "0.0.0.0:9090", "secret": ""},
        "cache": cache,
    })
}

fn given(config: &Path) -> PathBuf {
    config.with_file_name("password.given")
}

pub fn prepare(config: &Path, password: Option<&str>, local_dns: Option<&str>) -> Result<()> {
    if !config.exists() {
        let dir = config.parent().context("invalid config path")?;
        fs::create_dir_all(dir).with_context(|| format!("create {}", dir.display()))?;
        put(config, &serde_json::to_string_pretty(&fresh(&dir.join("cache"), local_dns))?)
            .with_context(|| format!("write {}", config.display()))?;
        tracing::info!(target: "rynet", "new config {}: everything goes directly until a subscription is added", config.display());
    }
    let Some(password) = password.filter(|p| !p.is_empty()) else { return Ok(()) };
    if fs::read_to_string(given(config)).is_ok_and(|old| old == password) {
        return Ok(());
    }
    if let Err(e) = check(password) {
        tracing::warn!(target: "rynet", "password from the install settings is not used: {e}");
        return Ok(());
    }
    let text = fs::read_to_string(config).with_context(|| format!("read {}", config.display()))?;
    put(config, &with_password(&text, password)?).with_context(|| format!("write {}", config.display()))?;
    put(&given(config), password).context("remember the password from the install settings")?;
    tracing::info!(target: "rynet", "panel password set from the install settings");
    Ok(())
}

pub fn trusted(host: Option<&str>, origin: Option<&str>) -> bool {
    let Some(host) = host else { return false };
    let bare = match host.strip_prefix('[') {
        Some(v6) => v6.split(']').next().unwrap_or(""),
        None => host.rsplit_once(':').map_or(host, |(h, _)| h),
    };
    (bare == "localhost" || bare.parse::<IpAddr>().is_ok())
        && origin.is_none_or(|o| o.strip_prefix("http://").or_else(|| o.strip_prefix("https://")) == Some(host))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt;

    fn dir(name: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("rynet-setup-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        d
    }

    fn secret(p: &Path) -> String {
        serde_json::from_str::<Value>(&fs::read_to_string(p).unwrap()).unwrap()["api"]["secret"].as_str().unwrap().to_string()
    }

    #[test]
    fn a_fresh_config_loads_and_is_private() {
        let d = dir("fresh");
        let p = d.join("router.json");
        prepare(&p, None, Some("127.0.0.1")).unwrap();
        assert_eq!(fs::metadata(&p).unwrap().permissions().mode() & 0o777, 0o600);
        let cfg = crate::plan::RouterConfig::parse(&fs::read_to_string(&p).unwrap()).unwrap();
        assert_eq!((cfg.cache, cfg.rules), (d.join("cache"), vec!["MATCH,DIRECT".to_string()]));
        assert!(cfg.api.unwrap().secret.is_empty());
        fs::remove_dir_all(d).unwrap();
    }

    #[test]
    fn a_password_from_the_install_settings_counts_once() {
        let d = dir("env");
        let p = d.join("router.json");
        prepare(&p, Some("first-password"), None).unwrap();
        assert_eq!(secret(&p), "first-password");
        put(&p, &with_password(&fs::read_to_string(&p).unwrap(), "from the panel").unwrap()).unwrap();
        prepare(&p, Some("first-password"), None).unwrap();
        assert_eq!(secret(&p), "from the panel");
        prepare(&p, Some("forgot-it"), None).unwrap();
        assert_eq!(secret(&p), "forgot-it");
        prepare(&p, Some("short"), None).unwrap();
        assert_eq!(secret(&p), "forgot-it");
        fs::remove_dir_all(d).unwrap();
    }

    #[test]
    fn a_write_cut_short_does_not_block_the_next() {
        let d = dir("cut");
        fs::create_dir_all(&d).unwrap();
        let p = d.join("router.json");
        fs::write(p.with_extension("tmp"), "half").unwrap();
        put(&p, "whole").unwrap();
        assert_eq!(fs::read_to_string(&p).unwrap(), "whole");
        fs::remove_dir_all(d).unwrap();
    }

    #[test]
    fn only_the_routers_own_page_sets_the_first_password() {
        for (host, origin, ok) in [
            (Some("192.168.1.10"), Some("http://192.168.1.10"), true),
            (Some("192.168.1.1:9090"), Some("http://192.168.1.1:9090"), true),
            (Some("[fd00::1]:9090"), None, true),
            (Some("192.168.1.10"), Some("https://evil.example"), false),
            (Some("evil.example"), Some("http://evil.example"), false),
            (Some("192.168.1.10"), Some("null"), false),
            (None, None, false),
        ] {
            assert_eq!(trusted(host, origin), ok, "{host:?} {origin:?}");
        }
    }

    #[test]
    fn passwords() {
        assert!(check("1234567").is_err() && check("12345678").is_ok() && check("пароль-8").is_ok() && check(" 12345678").is_err());
        assert!(same("abc", "abc") && !same("abc", "abd") && !same("abc", "ab"));
    }
}
