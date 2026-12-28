use crate::app::{App, Phase};
use crate::local;
use crate::model::by_remarks;
use crate::util::now_s;

const GAP_S: i64 = 30 * 60;
const FRESH_S: i64 = 5 * 60;

fn due(updated: i64, tried: i64, now: i64) -> bool {
    !(0..FRESH_S).contains(&(now - updated)) && !(0..GAP_S).contains(&(now - tried))
}

fn moved(was: &str, now: &str) -> bool {
    !was.is_empty() && !now.is_empty() && was != now
}

impl App {
    pub fn renew(&mut self) {
        if !self.settings.sub_renew || !self.online || self.offline || self.stopping {
            return;
        }
        let used = if self.phase == Phase::On { &self.connected_server } else { &self.pending_server }.sub.clone();
        let Some(updated) = self.sub(&used).filter(|s| s.url != local::URL).map(|s| s.updated) else { return };
        let now = now_s();
        if !due(updated, self.renewed.get(&used).copied().unwrap_or(0), now) {
            return;
        }
        self.renewed.insert(used.clone(), now);
        self.renewing = Some(used.clone());
        self.refresh(&used);
    }

    pub fn follow(&mut self, renewed: bool) -> bool {
        let used = match self.phase {
            _ if !self.settings.sub_renew || self.stopping || self.offline => return false,
            Phase::On if self.server_down || self.flaps.is_down() => &self.connected_server,
            Phase::Wait if !self.failure.is_empty() => &self.pending_server,
            Phase::Fail if renewed => &self.pending_server,
            _ => return false,
        };
        if self.servers_sub != used.sub || !self.is_current(&used.sub) {
            return false;
        }
        let new = match by_remarks(&self.servers, &used.remarks) {
            Some(s) => self.settings.profile.as_ref() == Some(&used.remarks) && moved(&used.link, &s.link),
            None => self.phase != Phase::On,
        };
        if !new {
            return false;
        }
        if self.phase == Phase::Wait {
            self.phase = Phase::Off;
        }
        self.connect_selected();
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_dead_server_refreshes_the_subscription_once_in_half_an_hour() {
        let now = 1_000_000;
        assert!(due(now - 6 * 60, 0, now));
        assert!(!due(now - 4 * 60, 0, now));
        assert!(!due(now - 3600, now - 29 * 60, now));
        assert!(due(now - 3600, now - 30 * 60, now));
        assert!(due(now + 3600, now + 3600, now), "a clock set back");
    }

    #[test]
    fn only_known_and_different_settings_count_as_new() {
        assert!(moved("vless://a@h:1", "vless://a@h:2"));
        assert!(!moved("vless://a@h:1", "vless://a@h:1"));
        assert!(!moved("", "vless://a@h:1") && !moved("vless://a@h:1", ""));
    }
}
