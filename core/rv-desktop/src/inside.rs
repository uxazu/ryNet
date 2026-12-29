//! Downloads of the core itself. The firewall lets the core out, so it has to keep the kill switch on its own:
//! with it on, every socket to the outside is bound to the tunnel, and what was opened before is dropped.

use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, TcpStream};
use std::time::{Duration, Instant};

use socket2::{Domain, Protocol, Socket, Type};
use ureq::config::Config;
use ureq::unversioned::resolver::DefaultResolver;
use ureq::unversioned::transport::{
    Buffers, ConnectProxyConnector, ConnectionDetails, Connector, Either, LazyBuffers, NextTimeout, RustlsConnector, Transport,
};
use ureq::{Agent, Error};

/// The addresses of the tunnel while the kill switch is on.
type Inside = fn() -> Option<Vec<IpAddr>>;

/// `near` tells the addresses that are reached directly, the local network.
pub fn agent(config: Config, inside: Inside, near: fn(IpAddr) -> bool) -> Agent {
    let connector = ().chain(ConnectProxyConnector::default()).chain(Bound(inside, near)).chain(RustlsConnector::default());
    Agent::with_parts(config, connector, DefaultResolver::default())
}

#[derive(Debug)]
struct Bound(Inside, fn(IpAddr) -> bool);

#[derive(Debug)]
struct Wire {
    stream: TcpStream,
    way: Way,
    buffers: LazyBuffers,
}

#[derive(Clone, Copy, Debug)]
enum Way {
    /// The local network, or bound to the tunnel.
    Safe(IpAddr),
    /// Past the vpn: only while the kill switch is off.
    Open(IpAddr, Inside),
}

impl Way {
    fn check(&self) -> std::io::Result<()> {
        match self {
            Way::Open(_, inside) if inside().is_some() => Err(std::io::ErrorKind::ConnectionAborted.into()),
            _ => Ok(()),
        }
    }
}

const STEP: Duration = Duration::from_millis(50);

fn limit(t: &NextTimeout) -> Duration {
    (*t.after).clamp(Duration::from_millis(1), Duration::from_secs(300))
}

fn late(e: std::io::Error, t: &NextTimeout) -> Error {
    match e.kind() {
        std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock => Error::Timeout(t.reason),
        _ => e.into(),
    }
}

/// Windows gives the address of the other side before it has answered, so there the socket is asked itself.
#[cfg(windows)]
fn connected(s: &Socket) -> std::io::Result<bool> {
    use std::os::windows::io::AsRawSocket;
    use windows_sys::Win32::Networking::WinSock::{POLLOUT, WSAPOLLFD, WSAPoll};
    let mut fd = WSAPOLLFD { fd: s.as_raw_socket() as _, events: POLLOUT, revents: 0 };
    if unsafe { WSAPoll(&mut fd, 1, 0) } < 0 {
        return Err(std::io::Error::last_os_error());
    }
    Ok(fd.revents & POLLOUT != 0 && s.take_error()?.map_or(Ok(true), Err)?)
}

#[cfg(not(windows))]
fn connected(s: &Socket) -> std::io::Result<bool> {
    Ok(s.peer_addr().is_ok())
}

fn open(way: Way, to: SocketAddr, wait: Duration) -> std::io::Result<TcpStream> {
    let (Way::Safe(from) | Way::Open(from, _)) = way;
    way.check()?;
    let s = Socket::new(Domain::for_address(to), Type::STREAM, Some(Protocol::TCP))?;
    s.bind(&SocketAddr::new(from, 0).into())?;
    s.set_nonblocking(true)?;
    match s.connect(&to.into()) {
        Err(e) if e.kind() != std::io::ErrorKind::WouldBlock => return Err(e),
        _ => {}
    }
    let begun = Instant::now();
    while !connected(&s)? {
        std::thread::sleep(STEP / 5);
        way.check()?;
        if let Some(e) = s.take_error()? {
            return Err(e);
        }
        if begun.elapsed() > wait {
            return Err(std::io::ErrorKind::TimedOut.into());
        }
    }
    s.set_nonblocking(false)?;
    s.set_tcp_nodelay(true)?;
    if matches!(way, Way::Open(..)) {
        s.set_linger(Some(Duration::ZERO))?;
    }
    Ok(s.into())
}

impl<In: Transport> Connector<In> for Bound {
    type Out = Either<In, Wire>;

    fn connect(&self, d: &ConnectionDetails, chained: Option<In>) -> Result<Option<Self::Out>, Error> {
        // Already connected through a proxy, by this very connector.
        if chained.is_some() {
            return Ok(chained.map(Either::A));
        }
        let mut last = std::io::Error::from(std::io::ErrorKind::NetworkUnreachable);
        let inside = (self.0)();
        let from = |to: IpAddr| {
            let any = if to.is_ipv4() { Ipv4Addr::UNSPECIFIED.into() } else { Ipv6Addr::UNSPECIFIED.into() };
            match &inside {
                _ if (self.1)(to) => Some(Way::Safe(any)),
                None => Some(Way::Open(any, self.0)),
                Some(ours) => ours.iter().copied().find(|ip| ip.is_ipv4() == to.is_ipv4()).map(Way::Safe),
            }
        };
        let ways: Vec<_> = d.addrs.iter().filter_map(|to| Some((from(to.ip())?, *to))).collect();
        let wait = (limit(&d.timeout) / ways.len().max(1) as u32).max(Duration::from_secs(1));
        for (way, to) in ways {
            match open(way, to, wait) {
                Ok(stream) => {
                    let buffers = LazyBuffers::new(d.config.input_buffer_size(), d.config.output_buffer_size());
                    return Ok(Some(Either::B(Wire { stream, way, buffers })));
                }
                Err(e) => last = e,
            }
        }
        Err(late(last, &d.timeout))
    }
}

impl Transport for Wire {
    fn buffers(&mut self) -> &mut dyn Buffers {
        &mut self.buffers
    }

    fn transmit_output(&mut self, amount: usize, timeout: NextTimeout) -> Result<(), Error> {
        self.way.check()?;
        self.stream.set_write_timeout(Some(limit(&timeout)))?;
        self.stream.write_all(&self.buffers.output()[..amount]).map_err(|e| late(e, &timeout))
    }

    fn await_input(&mut self, timeout: NextTimeout) -> Result<bool, Error> {
        let end = Instant::now() + limit(&timeout);
        let n = loop {
            self.way.check()?;
            self.stream.set_read_timeout(Some(STEP))?;
            match self.stream.read(self.buffers.input_append_buf()) {
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
                Err(e) if matches!(e.kind(), std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock) && Instant::now() < end => {}
                r => break r.map_err(|e| late(e, &timeout))?,
            }
        };
        self.buffers.input_appended(n);
        Ok(n > 0)
    }

    // A pooled connection may belong to a tunnel that is gone.
    fn is_open(&mut self) -> bool {
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicBool, Ordering};

    #[test]
    fn only_from_the_given_address() {
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/", server.local_addr().unwrap());
        let served = std::thread::spawn(move || {
            let (mut s, peer) = server.accept().unwrap();
            let _ = s.read(&mut [0; 2048]);
            s.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok").unwrap();
            peer.ip()
        });
        let from: IpAddr = "127.0.0.9".parse().unwrap();
        assert_eq!(agent(Config::default(), || Some(vec!["127.0.0.9".parse().unwrap()]), |_| false).get(&url).call().unwrap().body_mut().read_to_string().unwrap(), "ok");
        assert_eq!(served.join().unwrap(), from);
        assert!(agent(Config::default(), || Some(vec!["203.0.113.9".parse().unwrap()]), |_| false).get(&url).call().is_err());
        assert!(agent(Config::default(), || Some(vec![]), |_| false).get(&url).call().is_err());
    }

    // Windows takes its time to refuse: a connection that is only being made must not pass for a ready one.
    #[test]
    fn waits_for_the_answer() {
        let free = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap();
        assert!(open(Way::Safe(Ipv4Addr::UNSPECIFIED.into()), free, Duration::from_secs(5)).is_err());
    }

    #[test]
    fn a_download_from_before_the_kill_switch_is_dropped() {
        static ON: AtomicBool = AtomicBool::new(false);
        let server = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/", server.local_addr().unwrap());
        std::thread::spawn(move || {
            let (mut s, _) = server.accept().unwrap();
            let _ = s.read(&mut [0; 2048]);
            s.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 20\r\n\r\nhalf").unwrap();
            std::thread::sleep(Duration::from_secs(20));
        });
        let begun = Instant::now();
        let mut got = agent(Config::default(), || ON.load(Ordering::Relaxed).then(Vec::new), |_| false).get(&url).call().unwrap();
        ON.store(true, Ordering::Relaxed);
        assert!(got.body_mut().read_to_string().is_err());
        assert!(begun.elapsed() < Duration::from_secs(5));
    }
}
