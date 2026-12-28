use std::{
    collections::HashSet,
    fs::{self, OpenOptions},
    io,
    net::Ipv4Addr,
    os::{
        fd::{AsRawFd, IntoRawFd, OwnedFd},
        unix::fs::OpenOptionsExt,
    },
    path::PathBuf,
    rc::Rc,
    sync::Arc,
    thread,
};

use crate::control::{Choices, Cmd, Controller};
use anyhow::{Context, Result, bail, ensure};
use rv_config::{OutboundKind, Profile};
use rv_core::{
    dns,
    engine::{Engine, Gateway, Options},
    geo::{self, GeoData},
};
use serde_json::Value;
use tokio::{
    runtime::Builder,
    signal::unix::{SignalKind, signal},
    sync::{mpsc, oneshot, watch},
    task::LocalSet,
};

const USAGE: &str =
    "rynet-router --config ROUTER.json|PROFILE.json [--tun ry0] [--mtu 1500] [--workers 1] [--offload off|down|full] [--check]";

struct Args {
    path: PathBuf,
    tun: String,
    mtu: usize,
    workers: usize,
    offload: Offload,
    check: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Offload {
    Off,
    Down,
    Full,
}

impl Args {
    fn parse(mut args: impl Iterator<Item = String>) -> Result<Self> {
        let mut path = None;
        let mut tun = "ry0".to_owned();
        let mut mtu = 1500;
        let mut workers = 1;
        let mut offload = Offload::Off;
        let mut check = false;
        let mut seen = HashSet::new();
        while let Some(key) = args.next() {
            ensure!(seen.insert(key.clone()), "duplicate argument: {key}");
            let mut value = || args.next().with_context(|| format!("missing value for {key}"));
            match key.as_str() {
                "--config" => path = Some(PathBuf::from(value()?)),
                "--tun" => tun = value()?,
                "--mtu" => mtu = value()?.parse().context("invalid mtu")?,
                "--workers" => workers = value()?.parse().context("invalid workers")?,
                "--offload" => {
                    offload = match value()?.as_str() {
                        "off" => Offload::Off,
                        "down" => Offload::Down,
                        "full" => Offload::Full,
                        _ => bail!("offload must be off, down or full"),
                    }
                }
                "--check" => check = true,
                _ => bail!("{USAGE}"),
            }
        }
        ensure!(
            (1..libc::IFNAMSIZ).contains(&tun.len())
                && tun != "."
                && tun != ".."
                && tun.bytes().all(|c| c.is_ascii_alphanumeric() || b"-_.".contains(&c)),
            "invalid TUN name"
        );
        ensure!((576..=9000).contains(&mtu), "mtu must be 576..9000");
        ensure!((1..=64).contains(&workers), "workers must be 1..64");
        Ok(Self { path: path.context(USAGE)?, tun, mtu, workers, offload, check })
    }
}

pub(crate) struct Config {
    pub profile: Profile,
    pub geo: GeoData,
    pub fake_ip_filter: Vec<String>,
    pub fake: bool,
    pub sniff_ports: Vec<(u16, u16)>,
    pub sums: std::collections::HashMap<String, String>,
}

fn profile(text: &str) -> Result<Profile> {
    let v: Value = serde_json::from_str(text).map_err(|e| anyhow::anyhow!("invalid JSON at {}:{}", e.line(), e.column()))?;
    ensure!(v.is_object() && v["outbounds"].is_array(), "expected one Xray JSON object with outbounds");
    drop(v);
    let mut profiles = rv_config::parse_subscription(text).map_err(|_| anyhow::anyhow!("invalid Xray profile"))?;
    ensure!(profiles.len() == 1, "expected one profile");
    let profile = profiles.remove(0);
    let mut tags = HashSet::new();
    for (i, ob) in profile.outbounds.iter().enumerate() {
        ensure!(!ob.tag.trim().is_empty() && tags.insert(ob.tag.as_str()), "outbounds[{i}]: missing or duplicate tag");
        ensure!(
            !matches!(ob.kind, OutboundKind::Unsupported { .. } | OutboundKind::Plugin { .. }),
            "outbounds[{i}]: invalid or unsupported outbound"
        );
    }
    let first = profile.outbounds.first().context("missing outbound")?;
    let servers =
        profile.dns.as_ref().and_then(|d| d["servers"].as_array()).filter(|a| !a.is_empty()).context("explicit dns.servers required")?;
    for (i, s) in servers.iter().enumerate() {
        let addr = s.as_str().or_else(|| s["address"].as_str()).context("invalid DNS address")?;
        let (up, _) = dns::parse(addr, None).context("invalid DNS server")?;
        ensure!(
            !matches!(up, dns::Upstream::System) && up.endpoint().0.parse::<std::net::Ipv6Addr>().is_err(),
            "dns.servers[{i}]: expected explicit IPv4 resolver"
        );
    }
    let mut balancers = HashSet::new();
    if let Some(bs) = profile.routing.as_ref().and_then(|r| r.get("balancers")) {
        for b in bs.as_array().context("invalid routing.balancers")? {
            let tag = b["tag"].as_str().context("missing balancer tag")?;
            ensure!(!tag.is_empty() && !tags.contains(tag) && balancers.insert(tag), "duplicate or empty balancer tag");
            let selectors = b["selector"].as_array().context("missing balancer selector")?;
            ensure!(
                selectors
                    .iter()
                    .filter_map(Value::as_str)
                    .any(|s| profile.outbounds.iter().any(|o| o.kind.is_proxy() && o.tag.starts_with(s))),
                "empty balancer"
            );
            if let Some(f) = b.get("fallbackTag") {
                ensure!(f.as_str().is_some_and(|t| tags.contains(t)), "invalid balancer fallback");
            }
        }
    }
    let rules = match &profile.routing {
        Some(r) => r["rules"].as_array().context("invalid routing.rules")?.as_slice(),
        None => &[],
    };
    for (i, r) in rules.iter().enumerate() {
        let fields = r.as_object().context("expected routing rule")?;
        for (k, value) in fields {
            ensure!(
                matches!(
                    k.as_str(),
                    "type"
                        | "domain"
                        | "domains"
                        | "ip"
                        | "sourceIP"
                        | "source"
                        | "sourcePort"
                        | "except"
                        | "port"
                        | "network"
                        | "protocol"
                        | "outboundTag"
                        | "balancerTag"
                        | "ruleTag"
                ),
                "routing.rules[{i}]: unsupported field"
            );
            ensure!(!value.is_null(), "routing.rules[{i}]: null field");
            if k == "except" {
                ensure!(
                    value.as_array().is_some_and(|a| !a.is_empty()
                        && a.iter().all(|e| e.as_object().is_some_and(|o| !o.is_empty()
                            && o.keys().all(|k| matches!(
                                k.as_str(),
                                "domain" | "ip" | "sourceIP" | "sourcePort" | "port" | "network" | "protocol"
                            ))))),
                    "routing.rules[{i}]: invalid exception"
                );
            }
            if matches!(k.as_str(), "source" | "sourceIP" | "ip" | "domain" | "domains" | "protocol") {
                ensure!(
                    value.as_str().is_some_and(|s| !s.trim().is_empty())
                        || value
                            .as_array()
                            .is_some_and(|a| !a.is_empty() && a.iter().all(|e| e.as_str().is_some_and(|s| !s.trim().is_empty()))),
                    "routing.rules[{i}]: empty or invalid condition"
                );
            }
        }
        ensure!(!(fields.contains_key("source") && fields.contains_key("sourceIP")), "duplicate source");
        if let Some(n) = r.get("network") {
            ensure!(matches!(n.as_str(), Some("tcp" | "udp" | "tcp,udp" | "udp,tcp")), "invalid network");
        }
        let ok = match (r.get("outboundTag"), r.get("balancerTag")) {
            (Some(t), None) => t.as_str().is_some_and(|s| tags.contains(s)),
            (None, Some(t)) => t.as_str().is_some_and(|s| balancers.contains(s)),
            _ => false,
        };
        ensure!(ok, "routing.rules[{i}]: missing, ambiguous or unknown target");
    }
    if matches!(first.kind, OutboundKind::Freedom(_)) {
        ensure!(
            rules.last().is_some_and(|r| r["outboundTag"] == first.tag
                && matches!(r["network"].as_str(), Some("tcp,udp" | "udp,tcp"))
                && r.as_object().is_some_and(|o| o.keys().all(|k| matches!(k.as_str(), "type" | "network" | "outboundTag")))),
            "freedom first requires an explicit final tcp,udp rule to that outbound"
        );
    } else {
        ensure!(
            first.kind.is_proxy() || matches!(first.kind, OutboundKind::Blackhole { .. }),
            "first outbound must be a proxy or blackhole"
        );
    }
    Ok(profile)
}

impl Config {
    pub(crate) fn build(&self) -> Result<Rc<Engine>> {
        self.build_with(None)
    }

    pub(crate) fn build_with(&self, on_dial: Option<rv_core::engine::DialHook>) -> Result<Rc<Engine>> {
        let options = Options {
            ipv4_only: true,
            fake_dns: self.fake,
            background: !self.fake,
            gateway: Some(Gateway {
                fake_ip_filter: self.fake_ip_filter.clone(),
                on_dial,
                sniff_ports: self.sniff_ports.clone(),
                remote_resolve: self.fake,
            }),
            ..Default::default()
        };
        let e = Engine::new(&self.profile, &self.geo, None, &options).map_err(|e| anyhow::anyhow!("cannot initialize engine: {e}"))?;
        if let Some(w) = e.warnings.first() {
            bail!("profile generated {} engine warnings, refusing partial routing: {w}", e.warnings.len());
        }
        Ok(Rc::new(e))
    }
}

fn open_tun(name: &str, first: bool, multi: bool, offload: Offload) -> Result<OwnedFd> {
    let fd = OpenOptions::new().read(true).write(true).custom_flags(libc::O_NONBLOCK | libc::O_CLOEXEC).open("/dev/net/tun")?;
    let mut req: libc::ifreq = unsafe { std::mem::zeroed() };
    for (dst, src) in req.ifr_name.iter_mut().zip(name.bytes()) {
        *dst = src as libc::c_char;
    }
    let mut flags = libc::IFF_TUN | libc::IFF_NO_PI;
    if multi {
        flags |= libc::IFF_MULTI_QUEUE;
    }
    if first {
        flags |= libc::IFF_TUN_EXCL;
    }
    if offload != Offload::Off {
        flags |= libc::IFF_VNET_HDR;
    }
    req.ifr_ifru.ifru_flags = flags as libc::c_short;
    if unsafe { libc::ioctl(fd.as_raw_fd(), libc::TUNSETIFF, &mut req) } < 0 {
        return Err(io::Error::last_os_error()).context("TUNSETIFF");
    }
    Ok(fd.into())
}

#[derive(Debug)]
enum Event {
    Ready,
    Exit(usize),
}

fn apply(engine: &Engine, choices: &Choices) {
    for (group, order) in choices {
        engine.set_choices(group, order);
    }
}

fn worker(
    fd: OwnedFd,
    (mtu, tso): (usize, bool),
    cfg: Arc<Config>,
    stop: oneshot::Receiver<()>,
    tx: &mpsc::UnboundedSender<Event>,
    managed: Option<(Arc<Choices>, mpsc::UnboundedReceiver<Cmd>, rv_core::engine::DialHook)>,
) -> Result<()> {
    let rt = Builder::new_current_thread().enable_all().build()?;
    LocalSet::new().block_on(&rt, async move {
        let hook = managed.as_ref().map(|m| m.2.clone());
        let engine = cfg.build_with(hook.clone())?;
        drop(cfg);
        let handler = Rc::new(rv_host::EngineHandler::new(engine.clone()));
        match managed {
            Some((choices, mut cmds, _)) => {
                apply(&engine, &choices);
                let h = handler.clone();
                tokio::task::spawn_local(async move {
                    while let Some(cmd) = cmds.recv().await {
                        match cmd {
                            Cmd::Choices(c) => apply(&h.current(), &c),
                            Cmd::Engine(cfg, c) => match cfg.build_with(hook.clone()) {
                                Ok(e) => {
                                    apply(&e, &c);
                                    h.swap(e, true);
                                }
                                Err(e) => tracing::warn!(target: "rynet", "reload in worker: {e:#}"),
                            },
                        }
                    }
                });
            }
            None => {
                let probe = engine.clone();
                tokio::task::spawn_local(probe.watch_balancers());
            }
        }
        drop(engine);
        tokio::task::spawn_local(async {
            loop {
                tokio::time::sleep(std::time::Duration::from_secs(30)).await;
                crate::trim();
            }
        });
        let (_network, network) = watch::channel(0u64);
        let tun = rv_tun::Config {
            fd: fd.as_raw_fd(),
            mtu,
            v4: Some((Ipv4Addr::UNSPECIFIED, Ipv4Addr::new(0, 0, 0, 1))),
            v6: None,
            network,
            stack: rv_tun::Stack::User,
            tso,
        };
        rv_tun::run(tun, handler, stop, move |r| {
            if r.is_ok() {
                let _ = fd.into_raw_fd();
                let _ = tx.send(Event::Ready);
            }
        })
        .await?;
        Ok(())
    })
}

async fn serve(args: Args, cfg: Arc<Config>, ctl: Option<Rc<Controller>>) -> Result<()> {
    let mut term = signal(SignalKind::terminate())?;
    let mut interrupt = signal(SignalKind::interrupt())?;
    let mut hangup = signal(SignalKind::hangup())?;
    let queues = (0..args.workers).map(|i| open_tun(&args.tun, i == 0, args.workers > 1, args.offload)).collect::<Result<Vec<_>>>()?;
    let (tx, mut rx) = mpsc::unbounded_channel();
    let mut joins = Vec::new();
    let mut stops = Vec::new();
    let mut senders = Vec::new();
    let result = async {
        for (i, fd) in queues.into_iter().enumerate() {
            let (stop, recv) = oneshot::channel();
            let tx = tx.clone();
            let cfg = cfg.clone();
            let link = (args.mtu, args.offload == Offload::Full);
            let managed = ctl.as_ref().map(|c| {
                let (s, r) = mpsc::unbounded_channel();
                senders.push(s);
                (c.choices.borrow().clone(), r, c.dial_hook())
            });
            joins.push(thread::Builder::new().name(format!("ry-tun-{i}")).spawn(move || {
                struct Exit(usize, mpsc::UnboundedSender<Event>);
                impl Drop for Exit {
                    fn drop(&mut self) {
                        let _ = self.1.send(Event::Exit(self.0));
                    }
                }
                let exit = Exit(i, tx);
                worker(fd, link, cfg, recv, &exit.1, managed)
            })?);
            stops.push(stop);
        }
        drop(cfg);
        drop(tx);
        if let Some(c) = &ctl {
            c.attach(std::mem::take(&mut senders));
            tokio::task::spawn_local(c.clone().run());
            tokio::task::spawn_local(crate::api::serve(c.clone()));
            tokio::task::spawn_local(crate::control::serve_connect(c.clone()));
            tokio::task::spawn_local(crate::control::serve_mixed(c.clone()));
        }
        let mut ready = 0;
        loop {
            tokio::select! {
                _ = term.recv() => return Ok(()),
                _ = interrupt.recv() => return Ok(()),
                _ = hangup.recv() => if let Some(c) = &ctl {
                    let c = c.clone();
                    tokio::task::spawn_local(async move {
                        if let Err(e) = c.reload(true).await { tracing::warn!(target: "rynet", "reload: {e:#}"); }
                    });
                },
                event = rx.recv() => match event.context("all workers stopped")? {
                    Event::Exit(i) => bail!("worker {i} exited unexpectedly"),
                    Event::Ready => {
                        ready += 1;
                        if ready == args.workers {
                            println!("ready tun={} mtu={} workers={ready} offload={:?}", args.tun, args.mtu, args.offload);
                        }
                    }
                }
            }
        }
    }
    .await;
    for s in stops {
        let _ = s.send(());
    }
    let mut error = None;
    for (i, j) in joins.into_iter().enumerate() {
        if let Err(e) = j.join().map_err(|_| anyhow::anyhow!("panic")).and_then(|r| r) {
            error.get_or_insert(e.context(format!("worker {i}")));
        }
    }
    if let Some(e) = error {
        return Err(e);
    }
    result
}

pub(super) fn run() -> Result<()> {
    if std::env::args().nth(1).is_some_and(|s| s == "--help" || s == "-h") {
        println!("{USAGE}");
        return Ok(());
    }
    let args = Args::parse(std::env::args().skip(1))?;
    if !args.check {
        let var = |k: &str| std::env::var(k).ok();
        crate::setup::prepare(&args.path, var("RYNET_PASSWORD").as_deref(), var("RYNET_LOCAL_DNS").as_deref())?;
    }
    let text = fs::read_to_string(&args.path).context("read profile")?;
    let managed = serde_json::from_str::<Value>(&text)
        .ok()
        .is_some_and(|v| v.get("outbounds").is_none() && (v.get("groups").is_some() || v.get("subscriptions").is_some()));
    let rt = Builder::new_current_thread().enable_all().build()?;
    if managed {
        drop(text);
        let loaded = crate::control::assemble(&args.path, true)?;
        let range = loaded.cfg.dns.fake_range;
        ensure!(rv_core::dns::fake::set_base(range), "dns.fakeIpRange must be in 198.18.0.0/15");
        for w in &loaded.warnings {
            tracing::warn!(target: "rynet", "{w}");
        }
        if args.check {
            println!("ok: {} servers, {} groups, {} rules", loaded.nodes.len(), loaded.cfg.groups.len(), loaded.rule_count);
            return Ok(());
        }
        let cfg = loaded.config.clone();
        return LocalSet::new().block_on(&rt, async {
            let ctl = Controller::new(args.path.clone(), args.tun.clone(), loaded);
            serve(args, cfg, Some(ctl)).await
        });
    }
    let cfg = Arc::new(Config {
        profile: profile(&text)?,
        geo: geo::load_dir(args.path.parent().context("invalid profile path")?),
        fake_ip_filter: Vec::new(),
        fake: false,
        sniff_ports: Vec::new(),
        sums: Default::default(),
    });
    drop(text);
    LocalSet::new().block_on(&rt, async {
        drop(cfg.build()?);
        if args.check {
            println!("ok");
            return Ok(());
        }
        serve(args, cfg, None).await
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn command(line: &str) -> Result<Args> {
        Args::parse(line.split_whitespace().map(str::to_owned))
    }

    fn sample() -> Value {
        json!({
            "dns": {"servers": ["203.0.113.53"]},
            "outbounds":[
                {"tag":"direct","protocol":"freedom","settings":{}},
                {"tag":"block","protocol":"blackhole","settings":{}}
            ],
            "routing":{"rules":[
                {"type":"field","domain":["domain:blocked.invalid"],"outboundTag":"block"},
                {"type":"field","network":"tcp,udp","outboundTag":"direct"}
            ]}
        })
    }

    #[test]
    fn rejects_unknown_conditions() {
        for (key, value) in [("soruceIP", json!(["10.0.0.1"])), ("sourceIP", json!([])), ("network", json!("tpc"))] {
            let mut cfg = sample();
            cfg["routing"]["rules"][0][key] = value;
            assert!(profile(&cfg.to_string()).is_err());
        }
    }

    #[test]
    fn cli_checks_kernel_and_resource_bounds() {
        let args = command("--config /etc/rynet-router/profile.json --tun ry0 --mtu 1500 --workers 2 --check").unwrap();
        assert_eq!((args.tun.as_str(), args.workers, args.mtu, args.check), ("ry0", 2, 1500, true));
        for opts in [
            "--workers 0",
            "--workers 65",
            "--workers two",
            "--tun tun%d",
            "--tun .",
            "--tun ../x",
            "--tun abcdefghijklmnop",
            "--mtu 65536",
            "--mtu 100",
            "--tun a --tun b",
            "--unknown",
            "--mtu",
        ] {
            assert!(command(&format!("--config path {opts}")).is_err(), "{opts}");
        }
        assert!(command("--check").is_err());
    }

    #[test]
    fn prevent_direct_fallback_and_invalid_resolvers() {
        for (pointer, value) in [
            ("/dns", Value::Null),
            ("/dns/servers", json!([])),
            ("/dns/servers/0", json!("localhost")),
            ("/dns/servers/0", json!("::1")),
            ("/routing/rules", json!([])),
            ("/routing/rules/1/network", json!("udp")),
            ("/routing/rules/0/outboundTag", json!("missing")),
            ("/outbounds/1/tag", json!("direct")),
            ("/outbounds/1/protocol", json!("unknown")),
        ] {
            let mut cfg = sample();
            *cfg.pointer_mut(pointer).unwrap() = value;
            assert!(profile(&cfg.to_string()).is_err(), "{pointer}");
        }
        for bad in ["{}", "[]", "false", "secret://bad", "{ invalid-secret"] {
            let err = profile(bad).unwrap_err();
            assert!(!err.to_string().contains("secret"));
        }
    }

    #[tokio::test(flavor = "current_thread")]
    async fn validation_constructs_real_engine_without_tun() {
        let cfg = Config {
            profile: profile(&sample().to_string()).unwrap(),
            geo: GeoData::default(),
            fake_ip_filter: Vec::new(),
            fake: false,
            sniff_ports: Vec::new(),
            sums: Default::default(),
        };
        cfg.build().unwrap();
        let mut bad = sample();
        bad["routing"]["rules"][0]["domain"] = json!(["geosite:missing"]);
        let cfg = Config {
            profile: profile(&bad.to_string()).unwrap(),
            geo: GeoData::default(),
            fake_ip_filter: Vec::new(),
            fake: false,
            sniff_ports: Vec::new(),
            sums: Default::default(),
        };
        assert!(cfg.build().is_err());
    }

    #[test]
    fn two_workers_share_fake_dns_and_stop_cleanly() {
        use rv_tun::packet;
        use std::{os::unix::net::UnixDatagram, time::Duration};

        let mut data = sample();
        data["dns"]["servers"] = json!(["fakedns"]);
        let cfg = Arc::new(Config {
            profile: profile(&data.to_string()).unwrap(),
            geo: GeoData::default(),
            fake_ip_filter: Vec::new(),
            fake: false,
            sniff_ports: Vec::new(),
            sums: Default::default(),
        });
        let (tx, mut rx) = mpsc::unbounded_channel();
        let mut workers = Vec::new();
        for _ in 0..2 {
            let (socket, fd) = UnixDatagram::pair().unwrap();
            socket.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
            let (stop, recv) = oneshot::channel();
            let (cfg, tx) = (cfg.clone(), tx.clone());
            let join = thread::spawn(move || worker(fd.into(), (1500, false), cfg, recv, &tx, None));
            workers.push((socket, stop, join));
        }
        drop(tx);
        let mut answers = Vec::new();
        for (port, (socket, _, _)) in (40000..).zip(workers.iter()) {
            assert!(matches!(rx.blocking_recv(), Some(Event::Ready)));
            let client = format!("10.77.0.2:{port}").parse().unwrap();
            let dns = "203.0.113.53:53".parse().unwrap();
            let mut query = Vec::new();
            packet::build_udp(client, dns, &dns::query_for("router.invalid", dns::TYPE_A), &mut query);
            socket.send(&query).unwrap();
            let mut buf = [0; 1500];
            let n = socket.recv(&mut buf).unwrap();
            let pkt = packet::parse(&buf[..n]).unwrap();
            assert_eq!((pkt.src, pkt.src_port), (dns.ip(), 53));
            assert_eq!((pkt.dst, pkt.dst_port), (client.ip(), port));
            let ips = dns::addresses(&buf[pkt.payload_offset..pkt.total_len]);
            assert_eq!(ips.len(), 1);
            assert!(dns::fake::is_fake(ips[0]));
            answers.push(ips[0]);
        }
        assert_eq!(answers[0], answers[1]);
        for (_socket, stop, join) in workers {
            stop.send(()).unwrap();
            join.join().unwrap().unwrap();
        }
    }
}
