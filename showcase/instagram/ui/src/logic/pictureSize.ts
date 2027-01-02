export interface Size { width: number; height: number }

/**
 * A photo's size from its first bytes; null if they don't say. Never by decoding it: a small file can hold 400 megapixels,
 * which is more memory than the browser should give a preview.
 */
export async function sizeOf(file: Blob): Promise<Size | null> {
  const b = new DataView(await file.slice(0, 512 * 1024).arrayBuffer());
  const u8 = (i: number) => (i < b.byteLength ? b.getUint8(i) : 0);
  const word = (i: number) => String.fromCharCode(u8(i), u8(i + 1), u8(i + 2), u8(i + 3));
  if (b.byteLength >= 24 && b.getUint32(0) === 0x89504e47) return { width: b.getUint32(16), height: b.getUint32(20) };
  if (b.byteLength >= 30 && word(0) === "RIFF" && word(8) === "WEBP") {
    if (word(12) === "VP8X") return { width: 1 + (u8(24) | (u8(25) << 8) | (u8(26) << 16)), height: 1 + (u8(27) | (u8(28) << 8) | (u8(29) << 16)) };
    if (word(12) === "VP8 ") return { width: b.getUint16(26, true) & 0x3fff, height: b.getUint16(28, true) & 0x3fff };
    if (word(12) === "VP8L") {
      const bits = b.getUint32(21, true);
      return { width: 1 + (bits & 0x3fff), height: 1 + ((bits >> 14) & 0x3fff) };
    }
  }
  if (b.byteLength < 4 || b.getUint16(0) !== 0xffd8) return null;
  for (let i = 2; i + 9 < b.byteLength; ) {
    if (u8(i) !== 0xff) return null;
    const marker = u8(i + 1);
    const frame = marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker);
    if (frame) return { width: b.getUint16(i + 7), height: b.getUint16(i + 5) };
    if (marker === 0xff) i++;
    else i += 2 + b.getUint16(i + 2);
  }
  return null;
}
