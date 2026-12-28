/** Longest side kept for a photographed signature, in pixels. */
const MAX_SIDE = 1600;

/**
 * Turn a phone photo into an image any browser and PDF can show: camera
 * rotation applied (PDFs ignore the rotation tag), HEIC and other formats
 * re-encoded, and the size cut down. PNG and WebP keep their transparency.
 * Rejects when the browser cannot read the file as an image.
 */
export async function toSignaturePhoto(file: File): Promise<string> {
  const url = URL.createObjectURL(file);
  try {
    const image = new Image();
    image.src = url;
    await image.decode();

    const scale = Math.min(
      1,
      MAX_SIDE / Math.max(image.naturalWidth, image.naturalHeight),
    );
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
    canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
    const context = canvas.getContext("2d");
    if (!context) throw new Error("Canvas is not available");
    context.drawImage(image, 0, 0, canvas.width, canvas.height);

    const mayBeTransparent =
      file.type === "image/png" || file.type === "image/webp";
    return mayBeTransparent
      ? canvas.toDataURL("image/png")
      : canvas.toDataURL("image/jpeg", 0.92);
  } finally {
    URL.revokeObjectURL(url);
  }
}
