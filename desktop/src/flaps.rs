use std::collections::{HashMap, HashSet};

use crate::rules::Target;

const AGAIN_MS: i64 = 10 * 60_000;
const AVOID_MS: i64 = 30 * 60_000;

#[derive(Default)]
pub struct Flaps {
    down: bool,
    answered: Option<(Target, i64)>,
    failed: HashMap<Target, i64>,
}

impl Flaps {
    pub fn down(&mut self) {
        self.down = true;
    }

    pub fn is_down(&self) -> bool {
        self.down
    }

    pub fn answered(&mut self, t: &Target, now: i64) {
        if self.down {
            self.answered = Some((t.clone(), now));
        }
    }

    pub fn repeated(&self, t: &Target, now: i64) -> bool {
        self.answered.as_ref().is_some_and(|(was, at)| was == t && now - at < AGAIN_MS)
    }

    pub fn back(&mut self) {
        self.down = false;
        self.answered = None;
    }

    pub fn failed(&mut self, t: &Target, now: i64) {
        self.answered = None;
        self.failed.insert(t.clone(), now);
    }

    pub fn avoid(&mut self, now: i64) -> HashSet<Target> {
        self.failed.retain(|_, at| now - *at < AVOID_MS);
        self.failed.keys().cloned().collect()
    }

    pub fn clear(&mut self) {
        self.answered = None;
        self.failed.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn t(name: &str) -> Target {
        ("a".into(), name.into())
    }

    #[test]
    fn a_second_failure_after_an_answer_is_believed() {
        let mut f = Flaps::default();
        f.answered(&t("de"), 0);
        assert!(!f.repeated(&t("de"), 1));
        f.down();
        f.answered(&t("de"), 1_000);
        assert!(f.repeated(&t("de"), 200_000) && !f.repeated(&t("nl"), 200_000));
        assert!(!f.repeated(&t("de"), 1_000 + AGAIN_MS));
        f.back();
        assert!(!f.repeated(&t("de"), 2_000) && !f.is_down());
    }

    #[test]
    fn a_failed_server_is_avoided_for_half_an_hour_or_until_the_network_changes() {
        let mut f = Flaps::default();
        f.failed(&t("de"), 0);
        f.failed(&t("nl"), 60_000);
        assert_eq!(f.avoid(60_000).len(), 2);
        assert_eq!(f.avoid(AVOID_MS), HashSet::from([t("nl")]));
        f.clear();
        assert!(f.avoid(60_000).is_empty());
    }
}
