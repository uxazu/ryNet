//! Downloads that can only go through the tunnel: every socket to the outside is bound to its address.

use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, TcpStream};
use std::time::Duration;

use socket2::{Domain, Protocol, Socket, Type};
use ureq::config::Config;
use ureq::unversioned::resolver::DefaultResolver;
use ureq::unversioned::transport::{Buffers, ConnectionDetails, Connector, LazyBuffers, NextTimeout, RustlsConnector, Transport};
use ureq::{Agent, Error};

/// `near` tells the addresses that are reached directly, the local network.
pub fn agent(config: Config, from: Vec<IpAddr>, near: fn(IpAddr) -> bool) -> Agent {
    Agent::with_parts(config, Bound(from, near).chain(RustlsConnector::default()), DefaultResolver::default())
}

#[derive(Debug)]
struct Bound(Vec<IpAddr>, fn(IpAddr) -> bool);

#[derive(Debug)]
struct Wire {
    stream: TcpStream,
    buffers: LazyBuffers,
}

fn limit(t: &NextTimeout) -> Duration {
    (*t.after).clamp(Duration::from_millis(1), Duration::from_secs(300))
}

fn late(e: std::io::Error, t: &NextTimeout) -> Error {
    match e.kind() {
        std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock => Error::Timeout(t.reason),
        _ => e.into(),
    }
}

fn open(from: IpAddr, to: SocketAddr, wait: Duration) -> std::io::Result<TcpStream> {
    let s = Socket::new(Domain::for_address(to), Type::STREAM, Some(Protocol::TCP))?;
    s.bind(&SocketAddr::new(from, 0).into())?;
    s.connect_timeout(&to.into(), wait)?;
    s.set_tcp_nodelay(true)?;
    Ok(s.into())
}

impl Connector<()> for Bound {
    type Out = Wire;

    fn connect(&self, d: &ConnectionDetails, _: Option<()>) -> Result<Option<Wire>, Error> {
        let mut last = std::io::Error::from(std::io::ErrorKind::NetworkUnreachable);
        let from = |to: IpAddr| match to {
            _ if !(self.1)(to) => self.0.iter().copied().find(|ip| ip.is_ipv4() == to.is_ipv4()),
            IpAddr::V4(_) => Some(Ipv4Addr::UNSPECIFIED.into()),
            IpAddr::V6(_) => Some(Ipv6Addr::UNSPECIFIED.into()),
        };
        let ways: Vec<_> = d.addrs.iter().filter_map(|to| Some((from(to.ip())?, *to))).collect();
        let wait = (limit(&d.timeout) / ways.len().max(1) as u32).max(Duration::from_secs(1));
        for (from, to) in ways {
            match open(from, to, wait) {
                Ok(stream) => {
                    let buffers = LazyBuffers::new(d.config.input_buffer_size(), d.config.output_buffer_size());
                    return Ok(Some(Wire { stream, buffers }));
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
        self.stream.set_write_timeout(Some(limit(&timeout)))?;
        self.stream.write_all(&self.buffers.output()[..amount]).map_err(|e| late(e, &timeout))
    }

    fn await_input(&mut self, timeout: NextTimeout) -> Result<bool, Error> {
        self.stream.set_read_timeout(Some(limit(&timeout)))?;
        let n = loop {
            match self.stream.read(self.buffers.input_append_buf()) {
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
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
        assert_eq!(agent(Config::default(), vec![from], |_| false).get(&url).call().unwrap().body_mut().read_to_string().unwrap(), "ok");
        assert_eq!(served.join().unwrap(), from);
        assert!(agent(Config::default(), vec!["203.0.113.9".parse().unwrap()], |_| false).get(&url).call().is_err());
        assert!(agent(Config::default(), vec![], |_| false).get(&url).call().is_err());
    }
}
