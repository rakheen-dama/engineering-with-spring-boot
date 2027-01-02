// EXIF, GPS and XMP data: writing them into the photos the journeys post, and finding them in what is published.

interface Place {
  lat: number;
  lng: number;
  name: string;
}

const segment = (marker: number, data: Buffer) => {
  const head = Buffer.from([0xff, marker, 0, 0]);
  head.writeUInt16BE(data.length + 2, 2);
  return Buffer.concat([head, data]);
};

/** Degrees, minutes and seconds, as three fractions. */
function degrees(value: number): Buffer {
  const all = Math.round(Math.abs(value) * 3600 * 100);
  const numbers = [Math.floor(all / 360_000), 1, Math.floor((all % 360_000) / 6000), 1, all % 6000, 100];
  const bytes = Buffer.alloc(24);
  numbers.forEach((n, i) => bytes.writeUInt32BE(n, i * 4));
  return bytes;
}

type Entry = [tag: number, type: 2 | 3 | 4 | 5 | 1, count: number, value: Buffer];
/** One directory of a TIFF file, with its larger values right behind it. */
function directory(entries: Entry[], at: number): Buffer {
  const table = Buffer.alloc(2 + entries.length * 12 + 4);
  table.writeUInt16BE(entries.length, 0);
  const behind: Buffer[] = [];
  let next = at + table.length;
  entries.forEach(([tag, type, count, value], i) => {
    const o = 2 + i * 12;
    table.writeUInt16BE(tag, o);
    table.writeUInt16BE(type, o + 2);
    table.writeUInt32BE(count, o + 4);
    if (value.length <= 4) return void value.copy(table, o + 8);
    table.writeUInt32BE(next, o + 8);
    const even = value.length % 2 ? Buffer.concat([value, Buffer.alloc(1)]) : value;
    behind.push(even);
    next += even.length;
  });
  return Buffer.concat([table, ...behind]);
}
const text = (s: string) => Buffer.from(`${s}\0`, "latin1");
const short = (n: number) => Buffer.from([n >> 8, n & 255]);
const long = (n: number) => Buffer.from([n >>> 24, (n >> 16) & 255, (n >> 8) & 255, n & 255]);

/** A JPEG segment as a phone writes it: who made it, which way is up, and where it was. */
export function exif(orientation: number, { lat, lng, name }: Place): Buffer {
  const first = (gps: number): Entry[] => [
    [0x010e, 2, name.length + 1, text(name)], [0x010f, 2, 8, text("Halfcam")], [0x0112, 3, 1, short(orientation)], [0x8825, 4, 1, long(gps)],
  ];
  const gps = 8 + directory(first(0), 8).length;
  const where: Entry[] = [[0, 1, 4, Buffer.from([2, 3, 0, 0])], [1, 2, 2, text(lat < 0 ? "S" : "N")], [2, 5, 3, degrees(lat)], [3, 2, 2, text(lng < 0 ? "W" : "E")], [4, 5, 3, degrees(lng)]];
  return segment(0xe1, Buffer.concat([Buffer.from("Exif\0\0MM\0*\0\0\0\x08", "latin1"), directory(first(gps), 8), directory(where, gps)]));
}
export const xmp = ({ lat, lng, name }: Place): Buffer =>
  segment(0xe1, Buffer.from(`http://ns.adobe.com/xap/1.0/\0<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description xmlns:exif="http://ns.adobe.com/exif/1.0/" exif:GPSLatitude="${lat}" exif:GPSLongitude="${lng}" exif:UserComment="${name}"/></rdf:RDF></x:xmpmeta>`, "latin1"));

export interface Inspected {
  format: "jpeg" | "webp";
  width: number;
  height: number;
  /** EXIF, GPS, XMP, IPTC, a comment or a colour profile, by where it was found. */
  found: string[];
}

/** What a published picture holds beside its pixels. Anything that is no JPEG and no WebP is an error: an error page has no EXIF data either. */
export function inspect(file: Buffer, secrets: string[] = []): Inspected {
  const seen = file.subarray(0, 3).equals(Buffer.from([0xff, 0xd8, 0xff])) ? jpeg(file) : file.toString("latin1", 0, 4) === "RIFF" && file.toString("latin1", 8, 12) === "WEBP" ? webp(file) : null;
  if (!seen) throw new Error(`neither a JPEG nor a WebP: ${JSON.stringify(file.toString("latin1", 0, 40))}`);
  // And once more without any understanding of the format.
  const anywhere = [["EXIF", "Exif\0\0"], ["XMP", "http://ns.adobe.com/"], ["XMP", "exif:GPS"], ...secrets.map((s) => ["GPS", s])];
  for (const [what, bytes] of anywhere) if (file.includes(Buffer.from(bytes, "latin1")) && !seen.found.includes(what)) seen.found.push(what);
  return seen;
}

function jpeg(file: Buffer): Inspected {
  const found: string[] = [];
  let [width, height] = [0, 0];
  for (let at = 2; at + 4 <= file.length; ) {
    if (file[at] !== 0xff) throw new Error(`a broken JPEG: no segment at ${at}`);
    const marker = file[at + 1];
    if (marker === 0xff) { at++; continue; }
    const data = file.subarray(at + 4, at + 2 + file.readUInt16BE(at + 2));
    const begins = (s: string) => data.subarray(0, s.length).equals(Buffer.from(s, "latin1"));
    if (marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker)) [height, width] = [data.readUInt16BE(1), data.readUInt16BE(3)];
    if (marker === 0xe1 && begins("Exif\0\0")) found.push("EXIF", ...(hasGps(data.subarray(6)) ? ["GPS"] : []));
    else if (marker === 0xe1) found.push("XMP");
    if (marker === 0xe2 && begins("ICC_PROFILE")) found.push("colour profile");
    if (marker === 0xed) found.push("IPTC");
    if (marker === 0xfe) found.push("comment");
    if (marker === 0xda) return sized({ format: "jpeg", width, height, found });
    at += 2 + file.readUInt16BE(at + 2);
  }
  throw new Error("a broken JPEG: no picture in it");
}

function webp(file: Buffer): Inspected {
  const found: string[] = [];
  let [width, height] = [0, 0];
  if (file.readUInt32LE(4) + 8 > file.length) throw new Error("a broken WebP: it is cut off");
  for (let at = 12; at + 8 <= file.length; at += 8 + file.readUInt32LE(at + 4) + (file.readUInt32LE(at + 4) % 2)) {
    const [name, data] = [file.toString("latin1", at, at + 4), file.subarray(at + 8, at + 8 + file.readUInt32LE(at + 4))];
    if (name === "VP8 ") [width, height] = [data.readUInt16LE(6) & 0x3fff, data.readUInt16LE(8) & 0x3fff];
    if (name === "VP8L") [width, height] = [(data.readUInt32LE(1) & 0x3fff) + 1, ((data.readUInt32LE(1) >> 14) & 0x3fff) + 1];
    if (name === "EXIF") found.push("EXIF", ...(hasGps(data.subarray(data.toString("latin1", 0, 4) === "Exif" ? 6 : 0)) ? ["GPS"] : []));
    if (name === "XMP ") found.push("XMP");
    if (name === "ICCP") found.push("colour profile");
  }
  return sized({ format: "webp", width, height, found });
}
function sized(seen: Inspected): Inspected {
  if (!seen.width || !seen.height) throw new Error(`a broken ${seen.format}: it has no size`);
  return seen;
}

/** Whether the first directory of a TIFF file points to one about a place. */
function hasGps(tiff: Buffer): boolean {
  const little = tiff.toString("latin1", 0, 2) === "II";
  const u16 = (o: number) => (little ? tiff.readUInt16LE(o) : tiff.readUInt16BE(o));
  const at = little ? tiff.readUInt32LE(4) : tiff.readUInt32BE(4);
  for (let i = 0; i < u16(at); i++) if (u16(at + 2 + i * 12) === 0x8825) return true;
  return false;
}
