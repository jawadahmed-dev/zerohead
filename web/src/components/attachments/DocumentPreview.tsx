import { useEffect, useRef, useState } from "react";
import type { PDFDocumentLoadingTask, PDFDocumentProxy, RenderTask } from "pdfjs-dist";
import type { Attachment } from "../../api/types";
import { readBlob } from "../../lib/attachmentUpload";
import { csvPreview, documentLabel } from "../../lib/documents";
import { SafeMarkdown } from "../memory/SafeMarkdown";

export function DocumentPreview({ file, blob }: { file: Attachment; blob?: Blob }) {
  const type = documentLabel(file);
  return (
    <section className="document-preview" tabIndex={0} aria-label={`${type} preview`}>
      {type === "XLSX" || type === "Document" ? <p>Download this file to open it in another app.</p>
        : !blob ? <p>Loading document…</p>
        : type === "PDF" ? <Pdf blob={blob} /> : <TextPreview blob={blob} type={type} />}
    </section>
  );
}

const failed = "Could not show a preview. Download the file to open it in another app.";

function TextPreview({ blob, type }: { blob: Blob; type: string }) {
  const limit = type === "Markdown" ? 32 * 1024 : 256 * 1024;
  const [text, setText] = useState<string | null>();
  useEffect(() => {
    let live = true;
    void readBlob(blob.slice(0, limit)).then((buffer) => {
      if (live) setText(new TextDecoder().decode(buffer, { stream: blob.size > limit }));
    }, () => { if (live) setText(null); });
    return () => { live = false; };
  }, [blob, limit]);
  if (text === undefined) return <p>Loading document…</p>;
  if (text === null) return <p>{failed}</p>;
  if (type === "CSV") {
    const { rows, clipped } = csvPreview(text);
    return <>
      <p>Showing {rows.length} {rows.length === 1 ? "row" : "rows"}, up to 40 columns.
        {(clipped || blob.size > limit) && " Download for the full table."}</p>
      <table><tbody>{rows.map((row, i) => <tr key={i}>{row.map((cell, j) => <td key={j}>{cell}</td>)}</tr>)}</tbody></table>
    </>;
  }
  return <>
    {blob.size > limit && <p>Showing the first {limit / 1024} KB. Download for the full text.</p>}
    {type === "Markdown" ? <SafeMarkdown content={text} /> : <pre>{text}</pre>}
  </>;
}

/** Canvas only: no embedded viewer, forms, scripts, external resources or annotation links. */
function Pdf({ blob }: { blob: Blob }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const [doc, setDoc] = useState<PDFDocumentProxy | null>(null);
  const [page, setPage] = useState(1);
  const [drawn, setDrawn] = useState(0);
  const [error, setError] = useState(false);

  useEffect(() => {
    let live = true;
    let task: PDFDocumentLoadingTask | undefined;
    setDoc(null);
    setPage(1);
    setDrawn(0);
    setError(false);
    async function open() {
      const [pdf, worker, data] = await Promise.all([
        import("pdfjs-dist"), import("pdfjs-dist/build/pdf.worker.min.mjs?url"), readBlob(blob),
      ]);
      if (!live) return;
      pdf.GlobalWorkerOptions.workerSrc = worker.default;
      task = pdf.getDocument({ data, useWasm: false, useWorkerFetch: false, disableFontFace: true,
        maxImageSize: 16_000_000, canvasMaxAreaInBytes: 64_000_000, enableXfa: false });
      const opened = await task.promise;
      if (live) setDoc(opened);
    }
    void open().catch(() => { if (live) setError(true); });
    return () => { live = false; void task?.destroy(); };
  }, [blob]);

  useEffect(() => {
    if (!doc) return;
    let live = true;
    let render: RenderTask | undefined;
    async function draw() {
      const { AnnotationMode } = await import("pdfjs-dist");
      const sheet = await doc!.getPage(page);
      if (!live || !canvas.current) return;
      const base = sheet.getViewport({ scale: 1 });
      const scale = Math.min(1600 / base.width, 2400 / base.height);
      if (!Number.isFinite(scale) || scale <= 0) throw new Error("Invalid page size");
      const viewport = sheet.getViewport({ scale });
      canvas.current.width = Math.ceil(viewport.width);
      canvas.current.height = Math.ceil(viewport.height);
      render = sheet.render({ canvas: canvas.current, viewport, annotationMode: AnnotationMode.DISABLE });
      await render.promise;
      sheet.cleanup();
      if (live) setDrawn(page);
    }
    void draw().catch(() => { if (live) setError(true); });
    // A canvas takes one drawing at a time, so the page left behind is given up.
    return () => { live = false; render?.cancel(); };
  }, [doc, page]);

  if (error) return <p>{failed}</p>;
  const count = doc?.numPages ?? 0;
  return <>
    <div className="document-pages">
      <p role="status">{drawn === 0 ? "Loading PDF…" : `Page ${page} of ${count}`}</p>
      {count > 1 ? <>
        <button type="button" className="btn" disabled={page === 1} onClick={() => setPage(page - 1)}>Previous page</button>
        <button type="button" className="btn" disabled={page === count} onClick={() => setPage(page + 1)}>Next page</button>
      </> : null}
    </div>
    <canvas ref={canvas} aria-label={`Page ${page}`} hidden={drawn === 0} />
  </>;
}
