const MIB = 1024 * 1024;

/** contracts/storage.md, "The fingerprint": the size, the first and the last MiB. */
export async function fingerprint(file: Blob): Promise<string> {
  const [first, last] = await Promise.all([file.slice(0, MIB).arrayBuffer(), file.slice(Math.max(0, file.size - MIB)).arrayBuffer()]);
  const all = await new Blob([`${file.size}\n`, first, last]).arrayBuffer();
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", all));
  return Array.from(hash, (b) => b.toString(16).padStart(2, "0")).join("");
}
