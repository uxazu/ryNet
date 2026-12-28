#[cfg(target_os = "linux")]
mod api;
#[cfg(target_os = "linux")]
mod control;
#[cfg(target_os = "linux")]
mod fetch;
#[cfg(target_os = "linux")]
mod idna;
#[cfg(target_os = "linux")]
mod logbuf;
#[cfg(target_os = "linux")]
mod mrs;
#[cfg(target_os = "linux")]
mod plan;
#[cfg(target_os = "linux")]
mod router;
#[cfg(target_os = "linux")]
mod setup;
#[cfg(target_os = "linux")]
mod ui;

#[cfg(target_os = "linux")]
mod heap;

#[cfg(all(target_os = "linux", feature = "mimalloc"))]
#[global_allocator]
static ALLOC: heap::Counting<mimalloc::MiMalloc> = heap::Counting(mimalloc::MiMalloc);

#[cfg(all(target_os = "linux", not(feature = "mimalloc")))]
#[global_allocator]
static ALLOC: heap::Counting<std::alloc::System> = heap::Counting(std::alloc::System);

#[cfg(all(target_os = "linux", feature = "mimalloc"))]
pub fn trim() {
    unsafe { libmimalloc_sys::mi_collect(true) };
}

#[cfg(all(target_os = "linux", feature = "mimalloc"))]
fn tune_allocator() {
    const PURGE_DECOMMITS: libmimalloc_sys::mi_option_t = 5;
    const PURGE_DELAY: libmimalloc_sys::mi_option_t = 15;
    const ARENA_PURGE_MULT: libmimalloc_sys::mi_option_t = 24;
    unsafe {
        libmimalloc_sys::mi_option_set(PURGE_DECOMMITS, 1);
        libmimalloc_sys::mi_option_set(PURGE_DELAY, 0);
        libmimalloc_sys::mi_option_set(ARENA_PURGE_MULT, 1);
    }
}

#[cfg(all(target_os = "linux", not(feature = "mimalloc")))]
fn tune_allocator() {}

#[cfg(all(target_os = "linux", not(feature = "mimalloc"), target_env = "gnu"))]
pub fn trim() {
    unsafe { libc::malloc_trim(0) };
}

#[cfg(all(target_os = "linux", not(feature = "mimalloc"), not(target_env = "gnu")))]
pub fn trim() {}

#[cfg(target_os = "linux")]
fn main() -> anyhow::Result<()> {
    tune_allocator();
    use tracing_subscriber::prelude::*;
    tracing_subscriber::registry()
        .with(tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "warn,rynet=info".into()))
        .with(
            tracing_subscriber::fmt::layer()
                .with_target(false)
                .with_writer(std::io::stderr)
                .with_ansi(std::io::IsTerminal::is_terminal(&std::io::stderr())),
        )
        .with(logbuf::Capture)
        .init();
    router::run()
}

#[cfg(not(target_os = "linux"))]
fn main() {
    eprintln!("rynet-router requires Linux");
    std::process::exit(1);
}
