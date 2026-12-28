use std::{collections::VecDeque, fmt::Write, sync::Mutex, time::SystemTime};

use serde_json::{Value, json};
use tracing::{
    Event, Level, Subscriber,
    field::{Field, Visit},
};
use tracing_subscriber::{Layer, layer::Context};

const KEEP: usize = 500;

struct Line {
    seq: u64,
    at: u64,
    level: &'static str,
    text: String,
}

static BUF: Mutex<(u64, VecDeque<Line>)> = Mutex::new((0, VecDeque::new()));

pub struct Capture;

struct Msg(String);

impl Visit for Msg {
    fn record_debug(&mut self, f: &Field, v: &dyn std::fmt::Debug) {
        if f.name() == "message" {
            let _ = write!(self.0, "{v:?}");
        } else {
            let _ = write!(self.0, " {}={v:?}", f.name());
        }
    }
}

impl<S: Subscriber> Layer<S> for Capture {
    fn on_event(&self, e: &Event<'_>, _: Context<'_, S>) {
        let m = e.metadata();
        if m.target() != "rynet" || *m.level() > Level::INFO {
            return;
        }
        let mut msg = Msg(String::new());
        e.record(&mut msg);
        let level = match *m.level() {
            Level::ERROR => "error",
            Level::WARN => "warn",
            _ => "info",
        };
        let at = SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).map_or(0, |d| d.as_secs());
        let Ok(mut b) = BUF.lock() else { return };
        b.0 += 1;
        let seq = b.0;
        if b.1.len() == KEEP {
            b.1.pop_front();
        }
        b.1.push_back(Line { seq, at, level, text: msg.0 });
    }
}

pub fn since(after: u64) -> Value {
    let Ok(b) = BUF.lock() else { return json!({"lines": []}) };
    let lines: Vec<Value> =
        b.1.iter().filter(|l| l.seq > after).map(|l| json!({"seq": l.seq, "at": l.at, "level": l.level, "text": l.text})).collect();
    json!({"lines": lines, "last": b.0})
}
