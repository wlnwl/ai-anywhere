import type { RoomAttachment } from '../shared/room-attachments.js';

// Identify the file from the bytes hashed by the relay. This is a format check,
// never a claim about signing, installation or visual correctness.
export class WorkerFileProof {
  private head = Buffer.alloc(0);
  private tail = Buffer.alloc(0);
  private manifest = false;

  constructor(private readonly name: string) {}

  update(chunk: Buffer) {
    if (this.head.length < 32) {
      this.head = Buffer.concat([this.head, chunk.subarray(0, 32 - this.head.length)]);
    }
    if (!/\.apk$/i.test(this.name)) return;
    // The central directory contains the uncompressed UTF-8 entry names.
    // Keep overlaps small even when an HTTP chunk splits a directory header.
    const scan = this.tail.length ? Buffer.concat([this.tail, chunk]) : chunk;
    const name = 'AndroidManifest.xml';
    for (let at = scan.indexOf(name); at >= 0 && !this.manifest; at = scan.indexOf(name, at + 1)) {
      if (at >= 46 && scan.readUInt32LE(at - 46) === 0x02014b50 && scan.readUInt16LE(at - 18) === name.length)
        this.manifest = true;
    }
    this.tail = Buffer.from(scan.subarray(-80));
  }

  kind(): RoomAttachment['proofKind'] {
    const h = this.head;
    if (h.length < 24) return;
    if (h.readUInt32LE(0) === 0x04034b50) {
      if (this.manifest) return 'apk';
      return 'archive';
    }
    if ((h.subarray(0, 16).toString('hex') === '89504e470d0a1a0a0000000d49484452' && h.readUInt32BE(16) && h.readUInt32BE(20)) ||
        h.subarray(0, 3).toString('hex') === 'ffd8ff' ||
        (h.toString('latin1', 0, 4) === 'RIFF' && h.toString('latin1', 8, 12) === 'WEBP')) return 'image';
    if (h.toString('latin1', 0, 5) === '%PDF-') return 'pdf';
    if (h.toString('latin1', 0, 2) === 'MZ') return 'exe';
  }
}
