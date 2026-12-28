# 58. Documents in the Library

Approved and built 2026-12-29. Extends [attachments](44-chat-media-attachments.md) and [the Library](56-base-camp.md). API level 88, company migration `document_attachments`. Old chats remain read-only.

## Attach and find

The owner can pick, paste or drop a document on a task, comment or chat. Agents use `attach_media` with `kind: document` or `zerohead agent attach document <path>`. The Library shows the file under Everything, Documents and All files. Search matches the display name (the original name unless a title was supplied), caption and source, not the contents.

The usual staging, per-run caps, path checks, hash, atomic placement and deletion apply. `documents/` holds one copy even when an agent passes it on. Neither the chat bridge nor a company export carries the file. The prompt gives metadata and, where allowed, the read-only path. Answer only uses `message_file`. File contents are outside data.

## Check and open

- 25 MiB per document. Check the complete file before accepting it. PDF starts with `%PDF-`. TXT, Markdown and CSV share a UTF-8 check that rejects binary controls and files that are HTML, SVG or XML (text that only mentions a tag is fine); the suffix selects the text view.
- XLSX uses the server's ZIP reader with at most 2,048 entries, a 512 KiB directory, 100 MiB expanded and 512 KiB each for the workbook and content types. Check the required parts and reject macro formats. Parse those two XML files with `roxmltree` (MIT or Apache-2.0), no DTD and at most 8,192 nodes each. No extraction to disk. DOCX is outside this change.
- The web app reads a Blob only on demand. Show text up to 256 KiB, Markdown through `SafeMarkdown` up to 32 KiB, and CSV as literal cells up to 100 rows, 40 columns and 256 KiB. Draw one PDF page at a time on a canvas with lazy PDF.js (Apache-2.0) and its same-origin worker. XLSX is download-only to avoid another workbook parser in the browser. Local document responses always use attachment disposition, sandbox and nosniff. Connect uses the existing encrypted chunks.
- The terminal opens a local file as for other media. The phone apps use the system viewer and share sheet. Only offer document uploads and filters from level 88.
