import { expect, it, vi } from "vitest";
import { MAX_AUDIO_ATTACHMENT_BYTES } from "./attachmentUpload";
import { clipboardMedia, MAX_STAGED_FILES_PER_BATCH, validateMediaBatch } from "./clipboardMedia";

const image = new File(["x"], "image.png", { type: "image/png" });
const item = (file: File | null) => ({ kind: "file", getAsFile: () => file });

it("consumes a clipboard file once and assigns distinct names even within the same millisecond", () => {
  const now = vi.spyOn(Date, "now").mockReturnValue(123);
  try {
    const data = { items: [item(image), { kind: "string" }], files: [image] } as unknown as DataTransfer;
    const pasted = [...clipboardMedia(data), ...clipboardMedia(data)];
    expect(pasted).toHaveLength(2);
    expect(new Set(pasted.map((f) => f.name)).size).toBe(2);
    for (const f of pasted) {
      expect(f.name).toMatch(/^image-123-\d+\.png$/);
      expect(f.type).toBe(image.type);
      expect(f.size).toBe(image.size);
    }
  } finally {
    now.mockRestore();
  }
});

it("falls back to files, preserves meaningful names and handles nameless media", () => {
  const files = [["", "audio/mpeg"], ["blob", "audio/x-m4a"], ["audio.wav", "audio/wav"],
    ["video.mp4", "video/mp4"], ["Meeting.ogg", ""]].map(([name, type]) => new File(["a"], name!, { type }));
  const result = clipboardMedia({ items: [item(null)], files } as unknown as DataTransfer);
  expect(result.map((f) => f.name)).toEqual([
    expect.stringMatching(/^audio-.*\.mp3$/), expect.stringMatching(/^audio-.*\.m4a$/),
    expect.stringMatching(/^audio-.*\.wav$/), expect.stringMatching(/^video-.*\.mp4$/), "Meeting.ogg",
  ]);
});

it("renames only what the browser named, by the type of the file", () => {
  const names = (...files: [string, string][]) =>
    clipboardMedia({ files: files.map(([name, type]) => new File(["a"], name, { type })) } as unknown as DataTransfer).map((f) => f.name);
  expect(names(["my image.png", "image/png"], ["image of a cat.png", "image/png"], ["blob.tar.png", "image/png"])).toEqual([
    "my image.png", "image of a cat.png", "blob.tar.png",
  ]);
  expect(names(["Pasted image.png", "image/png"], ["pasted-image.jpg", "image/jpeg"], ["image.png", "application/octet-stream"], ["VIDEO.MP4", ""])).toEqual([
    expect.stringMatching(/^image-\d+-\d+\.png$/), expect.stringMatching(/^image-\d+-\d+\.jpg$/),
    expect.stringMatching(/^image-\d+-\d+\.png$/), expect.stringMatching(/^video-\d+-\d+\.mp4$/),
  ]);
  // Renamed, an SVG could pass for a picture that is allowed.
  expect(names(["image.svg", "image/svg+xml"])).toEqual(["image.svg"]);
});

it("takes media by its name when the browser gives no type, and nothing that only mentions one", () => {
  const taken = (name: string, type = "") => clipboardMedia({ files: [new File(["a"], name, { type })] } as unknown as DataTransfer).length;
  expect(["a.png", "a.jpg", "a.JPEG", "a.webm", "a.flac", "a.opus"].map((name) => taken(name))).toEqual([1, 1, 1, 1, 1, 1]);
  expect([taken("a.png.txt"), taken("png"), taken("a", "text/image/png"), taken("a.pdf", "application/pdf")]).toEqual([0, 0, 0, 0]);
});

it("counts every file over the limit, and says nothing of a limit that was not reached", () => {
  expect(validateMediaBatch([image], 0, true)).toEqual({ accepted: [image], rejected: [] });
  const over = validateMediaBatch([image, image, image], MAX_STAGED_FILES_PER_BATCH, true);
  expect(over.accepted).toEqual([]);
  expect(over.rejected).toEqual([expect.stringContaining("(3 skipped)")]);
});

it("leaves text and non-media alone", () => {
  expect(clipboardMedia({ items: [{ kind: "string" }], files: [new File(["a"], "file.txt")] } as unknown as DataTransfer))
    .toEqual([]);
});

it("reports blocked and oversized files without consuming batch slots", () => {
  const big = new File(["a"], "voice.wav");
  Object.defineProperty(big, "size", { value: MAX_AUDIO_ATTACHMENT_BYTES + 1 });
  const files = [new File(["a"], "image.svg", { type: "image/png" }), big, image, image];
  const batch = validateMediaBatch(clipboardMedia({ files } as unknown as DataTransfer), MAX_STAGED_FILES_PER_BATCH - 1, true);
  expect(batch.accepted).toHaveLength(1);
  expect(batch.rejected).toEqual([expect.stringContaining("SVG"), expect.stringContaining("25 MiB"),
    expect.stringContaining("16 files")]);
});
