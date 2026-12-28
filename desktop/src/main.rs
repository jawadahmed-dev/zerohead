#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod app;
mod browser;
mod flow;
mod git;
mod look;
mod notices;
mod notify;
mod private;
mod program;
mod rules;
mod server;
mod store;
mod tray;
mod updates;
mod view;
mod window;

fn main() {
    app::run();
}
