//! A header isn't enough for text or a workbook. Validate the exact bytes we keep.
use std::io::{Cursor, Read};
use std::path::Path;

use super::{AttachmentKind, MAX_DOCUMENT_ATTACHMENT_BYTES, SniffedFormat};

const INVALID: &str =
    "Choose a PDF, an XLSX spreadsheet without macros, or a UTF-8 CSV, text or Markdown file.";

pub(super) fn read(reader: impl Read) -> Result<Vec<u8>, String> {
    let mut bytes = Vec::new();
    reader
        .take(MAX_DOCUMENT_ATTACHMENT_BYTES + 1)
        .read_to_end(&mut bytes)
        .map_err(|_| "Could not read this document.")?;
    if bytes.len() as u64 > MAX_DOCUMENT_ATTACHMENT_BYTES {
        return Err("Documents must be 25 MiB or smaller.".into());
    }
    Ok(bytes)
}

pub(super) fn identify(bytes: &[u8], name: &str) -> Result<SniffedFormat, String> {
    if bytes.is_empty() || bytes.len() as u64 > MAX_DOCUMENT_ATTACHMENT_BYTES {
        return Err("Choose a nonempty document of 25 MiB or less.".into());
    }
    let suffix = Path::new(name)
        .extension()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    let (mime_type, ext) = if bytes.starts_with(b"%PDF-") {
        ("application/pdf", "pdf")
    } else if bytes.starts_with(b"PK\x03\x04") {
        workbook(bytes).ok_or(INVALID)?;
        (
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "xlsx",
        )
    } else {
        let text = std::str::from_utf8(bytes).map_err(|_| INVALID)?;
        if text
            .chars()
            .any(|c| c.is_control() && !matches!(c, '\t' | '\r' | '\n'))
            || is_markup(text)
        {
            return Err(INVALID.into());
        }
        // These three formats share the same byte representation. Only use the suffix
        // to choose a presentation after checking the whole stream as plain text.
        match suffix.as_str() {
            "csv" => ("text/csv", "csv"),
            "md" | "markdown" => ("text/markdown", "md"),
            "txt" | "" => ("text/plain", "txt"),
            _ => return Err(INVALID.into()),
        }
    };
    Ok(SniffedFormat {
        kind: AttachmentKind::Document,
        mime_type,
        ext,
        max_bytes: MAX_DOCUMENT_ATTACHMENT_BYTES,
    })
}

/// Whether the file is a web page, a drawing or XML under another name. Notes that only speak of
/// `Vec<u8>` or a `<div>` are fine: text is never served or drawn as a page.
fn is_markup(text: &str) -> bool {
    let mut rest = text.trim_start_matches(|c: char| c == '\u{feff}' || c.is_whitespace());
    while let Some(comment) = rest.strip_prefix("<!--") {
        let Some((_, after)) = comment.split_once("-->") else {
            return false;
        };
        rest = after.trim_start();
    }
    let Some(tag) = rest.strip_prefix('<') else {
        return false;
    };
    let name = tag
        .split(|c: char| c.is_whitespace() || matches!(c, '>' | '/'))
        .next()
        .unwrap_or("")
        .to_ascii_lowercase();
    matches!(
        name.as_str(),
        "!doctype" | "?xml" | "html" | "head" | "body" | "svg" | "script" | "iframe"
    )
}

fn workbook(bytes: &[u8]) -> Option<()> {
    // Ordinary single-volume ZIP only. Bound the directory before asking the ZIP
    // reader to allocate its index. Reject ZIP64 and duplicate or ambiguous names.
    let end = bytes.len().checked_sub(22)?;
    let trailer = &bytes[end..];
    if !trailer.starts_with(b"PK\x05\x06\0\0\0\0") || trailer[20..] != [0, 0] {
        return None;
    }
    let count = u16::from_le_bytes(trailer[10..12].try_into().ok()?) as usize;
    let directory = u32::from_le_bytes(trailer[12..16].try_into().ok()?) as usize;
    let start = u32::from_le_bytes(trailer[16..20].try_into().ok()?) as usize;
    if count > 2048 || directory > 512 * 1024 || start.checked_add(directory)? != end {
        return None;
    }
    let mut archive = zip::ZipArchive::new(Cursor::new(bytes)).ok()?;
    if archive.len() != count || archive.has_overlapping_files().ok()? {
        return None;
    }
    let mut names = std::collections::HashSet::new();
    let mut manifest = String::new();
    let mut book = String::new();
    let mut budget = 100 * 1024 * 1024_u64;
    let mut sheet = false;
    for index in 0..count {
        let entry = archive.by_index(index).ok()?;
        let name = entry.name().ok()?;
        let lower = name.to_ascii_lowercase();
        if entry.is_symlink()
            || entry.enclosed_name().is_none()
            || name.contains(['\\', '%', '\0'])
            || lower.contains("vba")
            || lower.contains("macrosheet")
            || !names.insert(lower)
        {
            return None;
        }
        let size = entry.size();
        budget = budget.checked_sub(size)?;
        if name.starts_with("xl/worksheets/") && name.ends_with(".xml") && size > 0 {
            sheet = true;
        }
        // Bound actual decompression too, including malicious size declarations.
        let actual = if name == "[Content_Types].xml" || name == "xl/workbook.xml" {
            if size > 512 * 1024 {
                return None;
            }
            let xml = if name == "xl/workbook.xml" {
                &mut book
            } else {
                &mut manifest
            };
            entry.take(size + 1).read_to_string(xml).ok()? as u64
        } else {
            std::io::copy(&mut entry.take(size + 1), &mut std::io::sink()).ok()?
        };
        if actual != size {
            return None;
        }
    }
    if !sheet
        || archive.by_name("xl/_rels/workbook.xml.rels").ok()?.size() == 0
        || archive.by_name("_rels/.rels").ok()?.size() == 0
    {
        return None;
    }
    let options = || roxmltree::ParsingOptions {
        nodes_limit: 8192,
        ..Default::default()
    };
    let workbook = roxmltree::Document::parse_with_options(&book, options()).ok()?;
    let types = roxmltree::Document::parse_with_options(&manifest, options()).ok()?;
    if !types.root_element().has_tag_name("Types")
        || !workbook.root_element().has_tag_name("workbook")
        || !workbook.descendants().any(|n| n.has_tag_name("sheet"))
    {
        return None;
    }
    let mut main = false;
    for node in types.root_element().children().filter(|n| n.is_element()) {
        let content = node.attribute("ContentType")?.to_ascii_lowercase();
        if content.contains("macro") || content.contains("vba") {
            return None;
        }
        if node.has_tag_name("Override") && node.attribute("PartName") == Some("/xl/workbook.xml") {
            if main
                || content
                    != "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"
            {
                return None;
            }
            main = true;
        }
    }
    main.then_some(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn signatures_and_text() {
        assert_eq!(identify(b"%PDF-1.7\n", "fake.txt").unwrap().ext, "pdf");
        assert_eq!(
            identify("café".as_bytes(), "notes.txt").unwrap().mime_type,
            "text/plain"
        );
        for data in [
            b"hi\x00".as_slice(),
            b"hello\xff",
            b"<ScRipt>alert()</Script>",
            b"  <svg/>",
            b"\xef\xbb\xbf<html>",
            b"<!-- a note -->\n<!DOCTYPE html>",
            b"<?xml version=\"1.0\"?><a/>",
            b"PK\x03\x04junk",
        ] {
            assert!(identify(data, "safe.md").is_err());
        }
        assert!(identify(b"hello", "fake.xlsx").is_err());
        for notes in [
            "# Types\n\nUse `Vec<u8>`, or <name> in the letter.",
            "<details>\n<summary>More</summary>\nText\n</details>",
            "<!-- draft --> Hello",
            "a < b",
        ] {
            assert_eq!(identify(notes.as_bytes(), "notes.md").unwrap().ext, "md");
        }
    }

    #[test]
    fn workbook_needs_the_parts_and_macro_free_manifest() {
        let package = |main: &str, extra: &str| {
            let mut zip = zip::ZipWriter::new(Cursor::new(Vec::new()));
            for name in [
                "xl/workbook.xml",
                "xl/_rels/workbook.xml.rels",
                "_rels/.rels",
                extra,
                "[Content_Types].xml",
            ] {
                zip.start_file(name, zip::write::SimpleFileOptions::default())
                    .unwrap();
                if name == "xl/workbook.xml" {
                    zip.write_all(b"<workbook><sheets><sheet/></sheets></workbook>")
                        .unwrap();
                    continue;
                }
                write!(
                    zip,
                    r#"<Types><Override PartName="/xl/workbook.xml" ContentType="{main}"/></Types>"#
                )
                .unwrap();
            }
            zip.finish().unwrap().into_inner()
        };
        let main = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
        let sheet = "xl/worksheets/sheet1.xml";
        assert_eq!(
            identify(&package(main, sheet), "report").unwrap().ext,
            "xlsx"
        );
        assert!(
            identify(
                &package(
                    "application/vnd.ms-excel.sheet.macroEnabled.main+xml",
                    sheet
                ),
                "a.xlsx"
            )
            .is_err()
        );
        assert!(identify(&package(main, "xl/vbaProject.bin"), "a.xlsx").is_err());
    }
}
