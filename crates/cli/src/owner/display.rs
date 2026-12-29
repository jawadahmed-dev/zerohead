//! One line per field in a table. Long answers and approvals are never clipped.
use serde_json::Value;
use std::fmt::Write;
use unicode_width::UnicodeWidthChar;
use zerohead_core::is_hidden_char;

pub(crate) fn safe(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut last = None;
    for c in text.chars() {
        if is_hidden_char(last.replace(c), c) || c.is_control() {
            let _ = write!(out, "⟨U+{:04X}⟩", u32::from(c));
        } else {
            out.push(c);
        }
    }
    out
}

/// The same for text that has several lines.
pub(crate) fn safe_lines(text: &str) -> String {
    let lines: Vec<String> = text.lines().map(safe).collect();
    lines.join("\n")
}

pub(super) fn words(text: &str) {
    for line in text.split('\n') {
        println!("  {}", safe(line));
    }
}

/// serde_json already escapes C0, but leaves DEL, C1 and direction overrides literal.
pub(crate) fn json_line(value: Value) {
    let mut out = String::new();
    let mut last = None;
    for c in value.to_string().chars() {
        if is_hidden_char(last.replace(c), c) || c.is_control() {
            for unit in c.encode_utf16(&mut [0; 2]) {
                let _ = write!(out, "\\u{unit:04x}");
            }
        } else {
            out.push(c);
        }
    }
    println!("{out}");
}

fn cell(text: &str, width: usize) -> String {
    let mut out = String::new();
    let mut left = width;
    let text = safe(text);
    let mut chars = text.chars().peekable();
    while let Some(c) = chars.next() {
        let size = c.width().unwrap_or(0);
        if size > left || (size == left && chars.peek().is_some()) {
            out.push('…');
            left -= 1;
            break;
        }
        out.push(c);
        left -= size;
    }
    out.push_str(&" ".repeat(left));
    out
}

pub(super) fn row<const N: usize>(widths: [usize; N], columns: [&str; N]) {
    let fields = columns
        .into_iter()
        .zip(widths)
        .map(|(text, width)| cell(text, width))
        .collect::<Vec<_>>();
    println!("{}", fields.join("  ").trim_end());
}
