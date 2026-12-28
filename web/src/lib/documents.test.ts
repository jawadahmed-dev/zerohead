import { expect, it } from "vitest";
import { csvPreview, downloadName } from "./documents";
import { clipboardMedia, validateMediaBatch } from "./clipboardMedia";

it("limits table previews and keeps quoted cells and formulas literal", () => {
  const csv = '"Line 1\nLine 2","He said ""hi""",=A1,\r\n';
  expect(csvPreview(csv)).toEqual({ rows: [["Line 1\nLine 2", 'He said "hi"', "=A1", ""]], clipped: false });
  expect(csvPreview(csv.repeat(101)).rows).toHaveLength(100);
  expect(csvPreview(",".repeat(60)).rows[0]).toHaveLength(40);
  expect(csvPreview(csv.repeat(101)).clipped).toBe(true);
});

it("takes documents only with support and leaves pasted words alone", () => {
  const files = ["md", "markdown", "txt", "csv", "xlsx", "pdf"].map(ext => new File(["data"], `file.${ext}`));
  const data = { items: [{ kind: "string" }], files } as unknown as DataTransfer;
  expect(clipboardMedia(data, true)).toEqual(files);
  expect(clipboardMedia(data, false)).toHaveLength(0);
  expect(validateMediaBatch(files, 0, true, true).accepted).toEqual(files);
  expect(validateMediaBatch(files, 0, true, false).accepted).toHaveLength(0);
  Object.defineProperty(files[0]!, "size", { value: 25 * 1024 * 1024 + 1 });
  expect(validateMediaBatch(files, 0, true, true).rejected[0]).toContain("25 MiB");
  expect(downloadName({ id: "1", kind: "document", title: "read.exe", mime_type: "text/plain", created_at: 1 })).toBe("read.exe.txt");
});
