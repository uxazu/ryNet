//! Kill switch for Windows.
//!
//! The filters are persistent, so the firewall keeps them when the core crashes, is killed or is restarted,
//! and over a reboot: only an explicit release opens the network again. A second set covers the start of
//! Windows, before the firewall service is up. Forwarded packets (WSL, containers, a shared connection) obey too. Everything is blocked except
//! the core itself, the tunnel, loopback, DHCP, neighbour discovery and the local network without its DNS.

use std::io;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::os::windows::ffi::OsStrExt;
use std::ptr::null_mut;

use windows_sys::Win32::Foundation::{FWP_E_FILTER_NOT_FOUND, FWP_E_SUBLAYER_NOT_FOUND, HANDLE};
use windows_sys::Win32::NetworkManagement::WindowsFilteringPlatform::*;
use windows_sys::core::GUID;

const SUBLAYER: GUID = GUID::from_u128(0x52c1_7f0e_8a44_4b7d_9d3b_6b1f_0c5a_e001);
const FILTERS: u128 = 0x52c1_7f0e_8a44_4b7d_9d3b_6b1f_0c5b_0000;
const FILTERS_MAX: u128 = 128;
const NAME: &str = "ryNet kill switch";

const OUT4: GUID = FWPM_LAYER_ALE_AUTH_CONNECT_V4;
const OUT6: GUID = FWPM_LAYER_ALE_AUTH_CONNECT_V6;
const IN4: GUID = FWPM_LAYER_ALE_AUTH_RECV_ACCEPT_V4;
const IN6: GUID = FWPM_LAYER_ALE_AUTH_RECV_ACCEPT_V6;

const FORWARD4: GUID = FWPM_LAYER_IPFORWARD_V4;
const FORWARD6: GUID = FWPM_LAYER_IPFORWARD_V6;

const FIRST: u8 = 15;
const NAMES: u8 = 10;
const NEAR: u8 = 5;
const REST: u8 = 0;

const TCP: u8 = 6;
const UDP: u8 = 17;
const ICMP6: u8 = 58;

const LAN4: [(Ipv4Addr, u8); 7] = [
    (Ipv4Addr::new(10, 0, 0, 0), 8),
    (Ipv4Addr::new(172, 16, 0, 0), 12),
    (Ipv4Addr::new(192, 168, 0, 0), 16),
    (Ipv4Addr::new(169, 254, 0, 0), 16),
    (Ipv4Addr::new(100, 64, 0, 0), 10),
    (Ipv4Addr::new(224, 0, 0, 0), 4),
    (Ipv4Addr::BROADCAST, 32),
];
const LAN6: [(Ipv6Addr, u8); 4] = [
    (Ipv6Addr::new(0xfe80, 0, 0, 0, 0, 0, 0, 0), 10),
    (Ipv6Addr::new(0xfc00, 0, 0, 0, 0, 0, 0, 0), 7),
    (Ipv6Addr::new(0xff02, 0, 0, 0, 0, 0, 0, 0), 16),
    (Ipv6Addr::new(0xff05, 0, 0, 0, 0, 0, 0, 0), 16),
];

fn check(code: u32) -> io::Result<()> {
    if code == 0 { Ok(()) } else { Err(io::Error::from_raw_os_error(code as i32)) }
}

fn gone(code: u32, missing: i32) -> io::Result<()> {
    if code == missing as u32 { Ok(()) } else { check(code) }
}

fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(Some(0)).collect()
}

struct Firewall(HANDLE);

impl Drop for Firewall {
    fn drop(&mut self) {
        unsafe { FwpmEngineClose0(self.0) };
    }
}

struct AppId(*mut FWP_BYTE_BLOB);

impl AppId {
    fn own() -> io::Result<AppId> {
        let exe: Vec<u16> = std::env::current_exe()?.as_os_str().encode_wide().chain(Some(0)).collect();
        let mut app = null_mut();
        check(unsafe { FwpmGetAppIdFromFileName0(exe.as_ptr(), &mut app) })?;
        Ok(AppId(app))
    }
}

impl Drop for AppId {
    fn drop(&mut self) {
        unsafe { FwpmFreeMemory0((&raw mut self.0).cast()) };
    }
}

fn field(key: GUID, kind: FWP_DATA_TYPE) -> FWPM_FILTER_CONDITION0 {
    let mut c = FWPM_FILTER_CONDITION0 { fieldKey: key, matchType: FWP_MATCH_EQUAL, ..Default::default() };
    c.conditionValue.r#type = kind;
    c
}

fn protocol(p: u8) -> FWPM_FILTER_CONDITION0 {
    let mut c = field(FWPM_CONDITION_IP_PROTOCOL, FWP_UINT8);
    c.conditionValue.Anonymous.uint8 = p;
    c
}

fn port(key: GUID, p: u16) -> FWPM_FILTER_CONDITION0 {
    let mut c = field(key, FWP_UINT16);
    c.conditionValue.Anonymous.uint16 = p;
    c
}

/// The interface is read by the firewall while the filter is added, so `luid` has to outlive that call.
fn interface(key: GUID, luid: &mut u64) -> FWPM_FILTER_CONDITION0 {
    let mut c = field(key, FWP_UINT64);
    c.conditionValue.Anonymous.uint64 = luid;
    c
}

fn loopback() -> FWPM_FILTER_CONDITION0 {
    let mut c = field(FWPM_CONDITION_FLAGS, FWP_UINT32);
    c.matchType = FWP_MATCH_FLAGS_ALL_SET;
    c.conditionValue.Anonymous.uint32 = FWP_CONDITION_FLAG_IS_LOOPBACK;
    c
}

struct Rules<'a> {
    firewall: &'a Firewall,
    name: Vec<u16>,
    next: u128,
    ids: Vec<u64>,
    kept: FWPM_FILTER_FLAGS,
}

impl Rules<'_> {
    fn add(&mut self, action: FWP_ACTION_TYPE, weight: u8, layers: &[GUID], conditions: &mut [FWPM_FILTER_CONDITION0]) -> io::Result<()> {
        for &layer in layers {
            if self.next >= FILTERS_MAX {
                return Err(io::Error::other("too many filters"));
            }
            let mut f = FWPM_FILTER0 { filterKey: GUID::from_u128(FILTERS + self.next), layerKey: layer, ..Default::default() };
            f.displayData.name = self.name.as_mut_ptr();
            f.subLayerKey = SUBLAYER;
            f.action.r#type = action;
            f.flags = self.kept | if action == FWP_ACTION_BLOCK { FWPM_FILTER_FLAG_CLEAR_ACTION_RIGHT } else { 0 };
            f.weight.r#type = FWP_UINT8;
            f.weight.Anonymous.uint8 = weight;
            f.numFilterConditions = conditions.len() as u32;
            f.filterCondition = if conditions.is_empty() { null_mut() } else { conditions.as_mut_ptr() };
            let mut id = 0;
            check(unsafe { FwpmFilterAdd0(self.firewall.0, &f, null_mut(), &mut id) })?;
            self.ids.push(id);
            self.next += 1;
        }
        Ok(())
    }

    fn permit(&mut self, weight: u8, layers: &[GUID], conditions: &mut [FWPM_FILTER_CONDITION0]) -> io::Result<()> {
        self.add(FWP_ACTION_PERMIT, weight, layers, conditions)
    }

    fn block(&mut self, weight: u8, layers: &[GUID], conditions: &mut [FWPM_FILTER_CONDITION0]) -> io::Result<()> {
        self.add(FWP_ACTION_BLOCK, weight, layers, conditions)
    }
}

impl Firewall {
    fn open() -> io::Result<Firewall> {
        let mut handle = null_mut();
        // No FWPM_SESSION_FLAG_DYNAMIC: the filters must outlive this process.
        check(unsafe { FwpmEngineOpen0(std::ptr::null(), 10, std::ptr::null(), &FWPM_SESSION0::default(), &mut handle) })?;
        Ok(Firewall(handle))
    }

    fn turn(&self, work: impl FnOnce() -> io::Result<()>) -> io::Result<()> {
        check(unsafe { FwpmTransactionBegin0(self.0, 0) })?;
        let done = work().and_then(|()| check(unsafe { FwpmTransactionCommit0(self.0) }));
        if done.is_err() {
            unsafe { FwpmTransactionAbort0(self.0) };
        }
        done
    }

    fn present(&self) -> bool {
        let mut found = null_mut();
        let code = unsafe { FwpmSubLayerGetByKey0(self.0, &SUBLAYER, &mut found) };
        if !found.is_null() {
            unsafe { FwpmFreeMemory0((&raw mut found).cast()) };
        }
        code == 0
    }

    fn clear(&self) -> io::Result<()> {
        for n in 0..FILTERS_MAX {
            gone(unsafe { FwpmFilterDeleteByKey0(self.0, &GUID::from_u128(FILTERS + n)) }, FWP_E_FILTER_NOT_FOUND)?;
        }
        gone(unsafe { FwpmSubLayerDeleteByKey0(self.0, &SUBLAYER) }, FWP_E_SUBLAYER_NOT_FOUND)
    }

    fn fill(&self, app: &AppId, tunnel: Option<u64>) -> io::Result<Vec<u64>> {
        let mut name = wide(NAME);
        let mut layer = FWPM_SUBLAYER0 { subLayerKey: SUBLAYER, flags: FWPM_SUBLAYER_FLAG_PERSISTENT, weight: u16::MAX, ..Default::default() };
        layer.displayData.name = name.as_mut_ptr();
        check(unsafe { FwpmSubLayerAdd0(self.0, &layer, null_mut()) })?;

        let mut rules = Rules { firewall: self, name, next: 0, ids: Vec::new(), kept: FWPM_FILTER_FLAG_PERSISTENT };
        let all = [OUT4, OUT6, IN4, IN6];

        let mut core = field(FWPM_CONDITION_ALE_APP_ID, FWP_BYTE_BLOB_TYPE);
        core.conditionValue.Anonymous.byteBlob = app.0;
        rules.permit(FIRST, &all, &mut [core])?;
        rules.permit(FIRST, &all, &mut [loopback()])?;
        if let Some(mut luid) = tunnel {
            rules.permit(FIRST, &[OUT4, OUT6], &mut [interface(FWPM_CONDITION_IP_NEXTHOP_INTERFACE, &mut luid)])?;
            rules.permit(FIRST, &[IN4, IN6], &mut [interface(FWPM_CONDITION_IP_LOCAL_INTERFACE, &mut luid)])?;
            rules.permit(FIRST, &[FORWARD4, FORWARD6], &mut [interface(FWPM_CONDITION_IP_FORWARD_INTERFACE, &mut luid)])?;
        }
        let dhcp = |mine, other| [protocol(UDP), port(FWPM_CONDITION_IP_LOCAL_PORT, mine), port(FWPM_CONDITION_IP_REMOTE_PORT, other)];
        rules.permit(FIRST, &[OUT4, IN4], &mut dhcp(68, 67))?;
        rules.permit(FIRST, &[OUT6, IN6], &mut dhcp(546, 547))?;
        // Router and neighbour discovery: for ICMP the firewall keeps the message type in the local port field.
        for kind in 133..=137 {
            rules.permit(FIRST, &[OUT6, IN6], &mut [protocol(ICMP6), port(FWPM_CONDITION_IP_LOCAL_PORT, kind)])?;
        }

        // The router's DNS would hand every name to the provider, so it is not a part of the open local network.
        for p in [UDP, TCP] {
            for dns in [53, 853] {
                rules.block(NAMES, &[OUT4, OUT6], &mut [protocol(p), port(FWPM_CONDITION_IP_REMOTE_PORT, dns)])?;
            }
        }
        for (net, len) in LAN4 {
            let mut range = FWP_V4_ADDR_AND_MASK { addr: net.to_bits(), mask: u32::MAX << (32 - u32::from(len)) };
            let mut c = field(FWPM_CONDITION_IP_REMOTE_ADDRESS, FWP_V4_ADDR_MASK);
            c.conditionValue.Anonymous.v4AddrMask = &mut range;
            rules.permit(NEAR, &[OUT4, IN4], &mut [c])?;
            c.fieldKey = FWPM_CONDITION_IP_DESTINATION_ADDRESS;
            rules.permit(NEAR, &[FORWARD4], &mut [c])?;
        }
        for (net, len) in LAN6 {
            let mut range = FWP_V6_ADDR_AND_MASK { addr: net.octets(), prefixLength: len };
            let mut c = field(FWPM_CONDITION_IP_REMOTE_ADDRESS, FWP_V6_ADDR_MASK);
            c.conditionValue.Anonymous.v6AddrMask = &mut range;
            rules.permit(NEAR, &[OUT6, IN6], &mut [c])?;
            c.fieldKey = FWPM_CONDITION_IP_DESTINATION_ADDRESS;
            rules.permit(NEAR, &[FORWARD6], &mut [c])?;
        }
        rules.block(REST, &all, &mut [])?;
        rules.block(REST, &[FORWARD4, FORWARD6], &mut [])?;
        rules.kept = FWPM_FILTER_FLAG_BOOTTIME;
        rules.permit(FIRST, &all, &mut [loopback()])?;
        rules.block(REST, &all, &mut [])?;
        Ok(rules.ids)
    }
}

/// Closes the network, or replaces the present rules in one step, without a moment in between.
/// Returns the filters as the firewall numbered them.
pub fn arm(tunnel: Option<u64>) -> io::Result<Vec<u64>> {
    let (firewall, app) = (Firewall::open()?, AppId::own()?);
    let mut ids = Vec::new();
    firewall.turn(|| {
        firewall.clear()?;
        ids = firewall.fill(&app, tunnel)?;
        Ok(())
    })?;
    Ok(ids)
}

/// Every filter of the last `arm` is still in the firewall. One put in its place gets another number.
pub fn intact(ids: &[u64]) -> bool {
    let Ok(firewall) = Firewall::open() else { return false };
    firewall.present()
        && ids.iter().zip(0u128..).all(|(&id, n)| {
            let mut found: *mut FWPM_FILTER0 = null_mut();
            let code = unsafe { FwpmFilterGetByKey0(firewall.0, &GUID::from_u128(FILTERS + n), &mut found) };
            if code != 0 || found.is_null() {
                return false;
            }
            let same = unsafe { (*found).filterId } == id;
            unsafe { FwpmFreeMemory0((&raw mut found).cast()) };
            same
        })
}

/// The local network, which stays open.
pub fn near(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(ip) => LAN4.iter().any(|(net, len)| (ip.to_bits() ^ net.to_bits()) >> (32 - u32::from(*len)) == 0),
        IpAddr::V6(ip) => LAN6.iter().any(|(net, len)| (ip.to_bits() ^ net.to_bits()) >> (128 - u32::from(*len)) == 0),
    }
}

pub fn disarm() -> io::Result<bool> {
    let firewall = Firewall::open()?;
    if !firewall.present() {
        return Ok(false);
    }
    firewall.turn(|| firewall.clear()).map(|()| true)
}

pub fn present() -> bool {
    Firewall::open().is_ok_and(|f| f.present())
}
