// Metadata parsing for common audio containers without external libraries.
// Returns presentation metadata plus technical properties used by Audio Details.

import { parsePositiveOrdinal, parseYear } from './util.js';

const utf8Decoder = new TextDecoder('utf-8');
const latin1Decoder = new TextDecoder('iso-8859-1');

function bytesOf(value) {
  if (value instanceof Uint8Array) return value;
  if (value instanceof ArrayBuffer) return new Uint8Array(value);
  return new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
}

function readBytes(view, start, end) {
  if (start < 0 || end > view.length || end <= start) return new Uint8Array(0);
  return view.subarray(start, end);
}

function latin1(view, start, end) {
  return latin1Decoder.decode(readBytes(view, start, end));
}

function utf8(view, start, end) {
  return utf8Decoder.decode(readBytes(view, start, end));
}

function decodeUtf16(view, start, end, bigEndian) {
  const out = [];
  let i = start;
  if (bigEndian === null && end - start >= 2) {
    if (view[start] === 0xff && view[start + 1] === 0xfe) {
      bigEndian = false;
      i += 2;
    } else if (view[start] === 0xfe && view[start + 1] === 0xff) {
      bigEndian = true;
      i += 2;
    }
  }
  for (; i + 1 < end; i += 2) {
    const code = bigEndian
      ? (view[i] << 8) | view[i + 1]
      : view[i] | (view[i + 1] << 8);
    if (code === 0) break;
    out.push(code);
  }
  return String.fromCharCode(...out);
}

function decodeText(view, start, end, encoding) {
  if (end <= start) return '';
  switch (encoding) {
    case 0: return latin1(view, start, end).replace(/\0+$/, '');
    case 2: return decodeUtf16(view, start, end, true).replace(/\0+$/, '');
    case 3: return utf8(view, start, end).replace(/\0+$/, '');
    case 1:
    default: return decodeUtf16(view, start, end, null).replace(/\0+$/, '');
  }
}

function syncSafe(view, offset, bytes = 4) {
  let value = 0;
  for (let i = 0; i < bytes; i += 1) value = (value << 7) | (view[offset + i] & 0x7f);
  return value;
}

function beUint32(view, offset) {
  return ((view[offset] << 24) >>> 0) + (view[offset + 1] << 16) + (view[offset + 2] << 8) + view[offset + 3];
}

function beUint64(view, offset) {
  return beUint32(view, offset) * 0x100000000 + beUint32(view, offset + 4);
}

function leUint32(view, offset) {
  return (view[offset] | (view[offset + 1] << 8) | (view[offset + 2] << 16) | (view[offset + 3] << 24)) >>> 0;
}

function startsWith(view, text, offset = 0) {
  if (offset + text.length > view.length) return false;
  for (let i = 0; i < text.length; i += 1) {
    if (view[offset + i] !== text.charCodeAt(i)) return false;
  }
  return true;
}

function removeUnsynchronization(view) {
  const out = new Uint8Array(view.length);
  let j = 0;
  for (let i = 0; i < view.length; i += 1) {
    out[j++] = view[i];
    if (view[i] === 0xff && view[i + 1] === 0x00) i += 1;
  }
  return out.subarray(0, j);
}

function emptyResult() {
  return {
    title: null,
    artist: null,
    album: null,
    albumArtist: null,
    trackNumber: null,
    discNumber: null,
    year: null,
    genre: null,
    durationMs: 0,
    picture: null,
    technical: {},
  };
}

/* ------------------------------------------------------------------ ID3v2 */

function parseId3Frames(tag, version, flags, result) {
  let body = tag;
  if (flags & 0x80) {
    body = removeUnsynchronization(tag);
  }
  let offset = 0;
  while (offset + 6 <= body.length) {
    let id;
    let size;
    let headerSize;
    if (version === 2) {
      id = latin1(body, offset, offset + 3);
      if (!/^[A-Z0-9]{3}$/.test(id)) break;
      size = (body[offset + 3] << 16) | (body[offset + 4] << 8) | body[offset + 5];
      headerSize = 6;
    } else {
      id = latin1(body, offset, offset + 4);
      if (!/^[A-Z0-9]{4}$/.test(id)) break;
      size = version === 4 ? syncSafe(body, offset + 4) : beUint32(body, offset + 4);
      headerSize = 10;
    }
    if (size <= 0 || offset + headerSize + size > body.length) break;
    const frame = body.subarray(offset + headerSize, offset + headerSize + size);
    parseId3Frame(id, frame, result);
    offset += headerSize + size;
  }
}

function parseId3Frame(id, frame, result) {
  if (!frame.length) return;
  const encoding = frame[0];
  const text = () => decodeText(frame, 1, frame.length, encoding).replace(/\0.*$/s, '').trim();
  switch (id) {
    case 'TIT2': case 'TT2': result.title = text(); break;
    case 'TPE1': case 'TP1': result.artist = text(); break;
    case 'TALB': case 'TAL': result.album = text(); break;
    case 'TPE2': case 'TP2': result.albumArtist = text(); break;
    case 'TRCK': case 'TRK': result.trackNumber = parsePositiveOrdinal(text()); break;
    case 'TPOS': case 'TPA': result.discNumber = parsePositiveOrdinal(text()); break;
    case 'TYER': case 'TYE': result.year = parseYear(text()); break;
    case 'TDRC': if (result.year === null) result.year = parseYear(text()); break;
    case 'TCON': case 'TCO': result.genre = text(); break;
    case 'APIC': case 'PIC': {
      if (result.picture) break;
      let mime;
      let cursor = 1;
      if (id === 'PIC') {
        mime = 'image/' + latin1(frame, cursor, cursor + 3).toLowerCase();
        cursor += 3;
      } else {
        const end = frame.indexOf(0, cursor);
        if (end < 0) break;
        mime = latin1(frame, cursor, end);
        cursor = end + 1;
      }
      cursor += 1; // picture type
      if (encoding === 1 || encoding === 2) {
        while (cursor + 1 < frame.length && !(frame[cursor] === 0 && frame[cursor + 1] === 0)) cursor += 2;
        cursor += 2;
      } else {
        const end = frame.indexOf(0, cursor);
        if (end < 0) break;
        cursor = end + 1;
      }
      if (cursor < frame.length) {
        result.picture = { mime: mime || 'image/jpeg', data: frame.slice(cursor) };
      }
      break;
    }
    default: break;
  }
}

function parseId3v1(block, result) {
  if (block.length < 128 || !startsWith(block, 'TAG')) return;
  const text = (start, end) => latin1(block, start, end).replace(/\0.*$/s, '').trim();
  result.title ??= text(3, 33) || null;
  result.artist ??= text(33, 63) || null;
  result.album ??= text(63, 93) || null;
  result.year ??= parseYear(text(93, 97));
  const comment = text(97, 127);
  if (block[125] === 0 && block[126] !== 0) result.trackNumber ??= block[126];
  else if (comment) result.comment = comment;
  const genre = block[127];
  if (genre !== 255 && genreNames[genre]) result.genre ??= genreNames[genre];
}

/* -------------------------------------------------------------------- MP3 */

const mpegBitrate = {
  1: {
    1: [0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448],
    2: [0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384],
    3: [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320],
  },
  2: {
    1: [0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256],
    2: [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160],
    3: [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160],
  },
};
const mpegSampleRates = { 1: [44100, 48000, 32000], 2: [22050, 24000, 16000], 2.5: [11025, 12000, 8000] };

function parseMp3Audio(audio, fileSize, result) {
  let offset = 0;
  while (offset + 4 <= audio.length && !(audio[offset] === 0xff && (audio[offset + 1] & 0xe0) === 0xe0)) offset += 1;
  if (offset + 4 > audio.length) return;
  const b1 = audio[offset + 1];
  const b2 = audio[offset + 2];
  const b3 = audio[offset + 3];
  const versionBits = (b1 >> 3) & 0x03;
  const layerBits = (b1 >> 1) & 0x03;
  if (versionBits === 1 || layerBits === 0) return;
  const version = versionBits === 3 ? 1 : versionBits === 2 ? 2 : 2.5;
  const layer = 4 - layerBits;
  const bitrateIndex = (b2 >> 4) & 0x0f;
  const sampleIndex = (b2 >> 2) & 0x03;
  if (bitrateIndex === 0 || bitrateIndex === 15 || sampleIndex === 3) return;
  const tableVersion = version === 1 ? 1 : 2;
  const bitrate = mpegBitrate[tableVersion][layer][bitrateIndex] * 1000;
  const sampleRate = mpegSampleRates[version][sampleIndex];
  const padding = (b2 >> 1) & 1;
  const samplesPerFrame = layer === 1 ? 384 : layer === 2 ? 1152 : version === 1 ? 1152 : 576;
  const frameLength = layer === 1
    ? Math.floor((12 * bitrate) / sampleRate + padding) * 4
    : Math.floor(((layer === 3 && version !== 1 ? 72 : 144) * bitrate) / sampleRate + padding);
  result.technical.codec = `MP${layer === 3 ? '3' : layer}`;
  result.technical.sampleRate = sampleRate;
  result.technical.channels = b3 >> 6 === 3 ? 1 : 2;
  result.technical.bitrateKbps = Math.round(bitrate / 1000);
  result.technical.lossless = false;

  const firstFrame = audio.subarray(offset, Math.min(audio.length, offset + Math.max(frameLength, 4096)));
  let xing = -1;
  for (const marker of ['Xing', 'Info']) {
    const found = indexOfText(firstFrame, marker);
    if (found >= 0) { xing = found; break; }
  }
  if (xing >= 0 && firstFrame.length >= xing + 12) {
    const flags = beUint32(firstFrame, xing + 4);
    if (flags & 1) {
      const frames = beUint32(firstFrame, xing + 8);
      if (frames > 0) result.durationMs = Math.round((frames * samplesPerFrame * 1000) / sampleRate);
    }
  }
  if (!result.durationMs && bitrate > 0) {
    const audioBytes = Math.max(0, fileSize - (result.technical.id3Size || 0));
    result.durationMs = Math.round((audioBytes * 8 * 1000) / bitrate);
  }
}

function indexOfText(view, text) {
  const first = text.charCodeAt(0);
  for (let i = 0; i + text.length <= view.length; i += 1) {
    if (view[i] !== first) continue;
    let match = true;
    for (let j = 1; j < text.length; j += 1) {
      if (view[i + j] !== text.charCodeAt(j)) { match = false; break; }
    }
    if (match) return i;
  }
  return -1;
}

/* ------------------------------------------------------------------- FLAC */

function parseFlacBlock(type, block, result) {
  if (type === 0 && block.length >= 34) {
    const sampleRate = (block[10] << 12) | (block[11] << 4) | (block[12] >> 4);
    const channels = ((block[12] >> 1) & 0x07) + 1;
    const bits = (((block[12] & 0x01) << 4) | (block[13] >> 4)) + 1;
    const totalSamples = (block[13] & 0x0f) * 0x100000000 + beUint32(block, 14);
    result.technical.codec = 'FLAC';
    result.technical.sampleRate = sampleRate;
    result.technical.channels = channels;
    result.technical.bitsPerSample = bits;
    result.technical.lossless = true;
    if (sampleRate > 0 && totalSamples > 0) result.durationMs = Math.round((totalSamples * 1000) / sampleRate);
  } else if (type === 4) {
    readVorbisComments(block, result, 0, false);
  } else if (type === 6 && !result.picture) {
    let cursor = 0;
    cursor += 4; // picture type
    const mimeLength = beUint32(block, cursor); cursor += 4;
    const mime = latin1(block, cursor, cursor + mimeLength); cursor += mimeLength;
    const descriptionLength = beUint32(block, cursor); cursor += 4 + descriptionLength;
    cursor += 16; // width, height, depth, colors
    const dataLength = beUint32(block, cursor); cursor += 4;
    result.picture = { mime: mime || 'image/jpeg', data: block.slice(cursor, cursor + dataLength) };
  }
}

function readVorbisComments(block, result, start, littleEndianLengths) {
  let cursor = start;
  const readLength = () => {
    if (cursor + 4 > block.length) return -1;
    const value = littleEndianLengths ? leUint32(block, cursor) : beUint32(block, cursor);
    cursor += 4;
    return value;
  };
  const vendorLength = readLength();
  if (vendorLength < 0 || vendorLength > block.length) return;
  cursor += vendorLength;
  const count = readLength();
  if (count < 0) return;
  for (let i = 0; i < count && cursor + 4 <= block.length; i += 1) {
    const length = readLength();
    if (length < 0 || cursor + length > block.length) break;
    const entry = utf8(block, cursor, cursor + length);
    cursor += length;
    const eq = entry.indexOf('=');
    if (eq <= 0) continue;
    const key = entry.slice(0, eq).toUpperCase();
    const value = entry.slice(eq + 1).trim();
    if (!value) continue;
    if (key === 'TITLE') result.title ??= value;
    else if (key === 'ARTIST') result.artist ??= value;
    else if (key === 'ALBUM') result.album ??= value;
    else if (key === 'ALBUMARTIST' || key === 'ALBUM ARTIST') result.albumArtist ??= value;
    else if (key === 'TRACKNUMBER') result.trackNumber ??= parsePositiveOrdinal(value);
    else if (key === 'DISCNUMBER') result.discNumber ??= parsePositiveOrdinal(value);
    else if (key === 'DATE' || key === 'YEAR') result.year ??= parseYear(value);
    else if (key === 'GENRE') result.genre ??= value;
    else if ((key === 'METADATA_BLOCK_PICTURE' || key === 'COVERART') && !result.picture) {
      try {
        const data = Uint8Array.from(atob(value), (c) => c.charCodeAt(0));
        parseFlacBlock(6, data, result);
      } catch { /* malformed picture is ignored like any other bad tag */ }
    }
  }
}

/* -------------------------------------------------------------------- Ogg */

function parseOggComments(head, result) {
  const vorbis = indexOfText(head, '\x03vorbis');
  const opus = indexOfText(head, 'OpusTags');
  let cursor = -1;
  if (vorbis >= 0) {
    cursor = vorbis + 7;
    const rateOffset = indexOfText(head, '\x01vorbis');
    if (rateOffset >= 0 && rateOffset + 16 <= head.length) {
      result.technical.channels = head[rateOffset + 11];
      result.technical.sampleRate = leUint32(head, rateOffset + 12);
      result.technical.codec = 'Vorbis';
      result.technical.lossless = false;
    }
  } else if (opus >= 0) {
    cursor = opus + 8;
    const opusHead = indexOfText(head, 'OpusHead');
    if (opusHead >= 0 && opusHead + 19 <= head.length) {
      result.technical.channels = head[opusHead + 9];
      result.technical.sampleRate = 48000;
      result.technical.codec = 'Opus';
      result.technical.lossless = false;
    }
  }
  if (cursor < 0 || cursor + 8 > head.length) return;
  readVorbisComments(head, result, cursor, true);
}

/* -------------------------------------------------------------------- MP4 */

function parseMp4(bytes, fileSize, result) {
  const visit = (start, end, path) => {
    let cursor = start;
    while (cursor + 8 <= end) {
      let size = beUint32(bytes, cursor);
      const type = latin1(bytes, cursor + 4, cursor + 8);
      let header = 8;
      if (size === 1 && cursor + 16 <= end) {
        size = beUint64(bytes, cursor + 8);
        header = 16;
      } else if (size === 0) {
        size = end - cursor;
      }
      if (size < header || cursor + size > end) break;
      const bodyStart = cursor + header;
      const bodyEnd = cursor + size;
      if (type === 'mvhd') parseMvhd(bytes, bodyStart, result);
      else if (type === 'ilst') parseIlst(bytes, bodyStart, bodyEnd, result);
      else if (['moov', 'udta', 'trak', 'mdia'].includes(type)) visit(bodyStart, bodyEnd, path + '/' + type);
      else if (type === 'meta') visit(bodyStart + 4, bodyEnd, path + '/meta');
      cursor += size;
    }
  };
  visit(0, bytes.length, '');
  if (result.durationMs) result.technical.lossless = false;
}

function parseMvhd(bytes, start, result) {
  const version = bytes[start];
  const timescale = version === 1 ? beUint32(bytes, start + 20) : beUint32(bytes, start + 12);
  const duration = version === 1 ? beUint64(bytes, start + 24) : beUint32(bytes, start + 16);
  if (timescale > 0 && duration > 0) result.durationMs = Math.round((duration * 1000) / timescale);
}

function parseIlst(bytes, start, end, result) {
  let cursor = start;
  while (cursor + 8 <= end) {
    const size = beUint32(bytes, cursor);
    const type = latin1(bytes, cursor + 4, cursor + 8);
    if (size < 8 || cursor + size > end) break;
    let inner = cursor + 8;
    while (inner + 8 <= cursor + size) {
      const dataSize = beUint32(bytes, inner);
      const dataType = latin1(bytes, inner + 4, inner + 8);
      if (dataSize < 8 || inner + dataSize > cursor + size) break;
      const payloadStart = inner + 16;
      const payloadEnd = inner + dataSize;
      if (dataType === 'data') {
        const kind = beUint32(bytes, inner + 8) & 0xffffff;
        const payload = bytes.subarray(payloadStart, payloadEnd);
        const text = () => utf8(payload, 0, payload.length).trim();
        switch (type) {
          case '©nam': result.title ??= text() || null; break;
          case '©ART': result.artist ??= text() || null; break;
          case '©alb': result.album ??= text() || null; break;
          case 'aART': result.albumArtist ??= text() || null; break;
          case '©day': result.year ??= parseYear(text()); break;
          case '©gen': case 'gnre': result.genre ??= text() || null; break;
          case 'trkn': if (payload.length >= 4) result.trackNumber ??= payload[3] || parsePositiveOrdinal(text()); break;
          case 'disk': if (payload.length >= 4) result.discNumber ??= payload[3] || parsePositiveOrdinal(text()); break;
          case 'covr': if (!result.picture) result.picture = { mime: kind === 14 ? 'image/png' : 'image/jpeg', data: payload.slice() }; break;
          default: break;
        }
      }
      inner += dataSize;
    }
    cursor += size;
  }
}

/* -------------------------------------------------------------------- WAV */

function parseWav(bytes, fileSize, result) {
  if (!startsWith(bytes, 'RIFF') || !startsWith(bytes, 'WAVE', 8)) return;
  result.technical.codec = 'PCM';
  result.technical.lossless = true;
  let cursor = 12;
  let dataSize = 0;
  while (cursor + 8 <= bytes.length) {
    const id = latin1(bytes, cursor, cursor + 4);
    const size = leUint32(bytes, cursor + 4);
    const start = cursor + 8;
    if (id === 'fmt ' && start + 16 <= bytes.length) {
      result.technical.channels = bytes[start + 2] | (bytes[start + 3] << 8);
      result.technical.sampleRate = leUint32(bytes, start + 4);
      result.technical.bitsPerSample = bytes[start + 14] | (bytes[start + 15] << 8);
      result.technical.bitrateKbps = Math.round((result.technical.sampleRate * result.technical.channels * result.technical.bitsPerSample) / 1000);
    } else if (id === 'data') {
      dataSize = size;
    } else if (id === 'LIST' && start + 4 <= bytes.length && startsWith(bytes, 'INFO', start)) {
      parseWavInfo(bytes, start + 4, Math.min(start + size, bytes.length), result);
    }
    cursor = start + size + (size % 2);
    if (size === 0) break;
  }
  if (result.technical.sampleRate && result.technical.channels && result.technical.bitsPerSample && dataSize > 0) {
    const bytesPerSecond = result.technical.sampleRate * result.technical.channels * (result.technical.bitsPerSample / 8);
    if (bytesPerSecond > 0) result.durationMs = Math.round((dataSize * 1000) / bytesPerSecond);
  }
}

function parseWavInfo(bytes, start, end, result) {
  let cursor = start;
  while (cursor + 8 <= end) {
    const id = latin1(bytes, cursor, cursor + 4);
    const size = leUint32(bytes, cursor + 4);
    const valueStart = cursor + 8;
    const valueEnd = Math.min(valueStart + size, end);
    const value = latin1(bytes, valueStart, valueEnd).replace(/\0+$/, '').trim();
    if (id === 'INAM') result.title ??= value || null;
    else if (id === 'IART') result.artist ??= value || null;
    else if (id === 'IPRD') result.album ??= value || null;
    else if (id === 'ITRK') result.trackNumber ??= parsePositiveOrdinal(value);
    else if (id === 'ICRD') result.year ??= parseYear(value);
    else if (id === 'IGNR') result.genre ??= value || null;
    cursor = valueStart + size + (size % 2);
  }
}

/* ---------------------------------------------------------------- dispatch */

class FileReader2 {
  constructor(file) {
    this.file = file;
  }

  async read(offset, length) {
    const end = Math.min(this.file.size, offset + length);
    if (end <= offset) return new Uint8Array(0);
    return new Uint8Array(await this.file.slice(offset, end).arrayBuffer());
  }
}

export async function parseAudioFile(file) {
  const result = emptyResult();
  result.technical.fileSize = file.size;
  result.technical.container = file.name.slice(file.name.lastIndexOf('.') + 1).toUpperCase();
  const reader = new FileReader2(file);
  const head = await reader.read(0, 12);
  if (head.length >= 3 && startsWith(head, 'ID3')) {
    const header = await reader.read(0, 10);
    const version = header[3];
    const flags = header[5];
    const tagSize = syncSafe(header, 6);
    const tag = await reader.read(10, Math.min(tagSize + 256, 32 * 1024 * 1024));
    result.technical.codec = 'MP3';
    result.technical.id3Size = 10 + tagSize;
    if (tagSize > 0 && tag.length >= tagSize) {
      parseId3Frames(tag.subarray(0, tagSize), version, flags, result);
    }
    const audio = await reader.read(10 + tagSize, 128 * 1024);
    parseMp3Audio(audio, file.size, result);
    const tail = await reader.read(Math.max(0, file.size - 128), 128);
    parseId3v1(tail, result);
  } else if (head.length >= 4 && latin1(head, 0, 4) === 'fLaC') {
    let offset = 4;
    let guard = 0;
    while (offset + 4 <= file.size && guard < 256) {
      guard += 1;
      const blockHeader = await reader.read(offset, 4);
      if (blockHeader.length < 4) break;
      const last = (blockHeader[0] & 0x80) !== 0;
      const type = blockHeader[0] & 0x7f;
      const length = (blockHeader[1] << 16) | (blockHeader[2] << 8) | blockHeader[3];
      if (length > 32 * 1024 * 1024) break;
      if ([0, 4, 6].includes(type)) {
        const block = await reader.read(offset + 4, length);
        parseFlacBlock(type, block, result);
      }
      offset += 4 + length;
      if (last) break;
    }
  } else if (head.length >= 4 && latin1(head, 0, 4) === 'OggS') {
    const comments = await reader.read(0, 256 * 1024);
    parseOggComments(comments, result);
    const tail = await reader.read(Math.max(0, file.size - 64 * 1024), 64 * 1024);
    let granule = null;
    for (let i = tail.length - 14; i >= 0; i -= 1) {
      if (tail[i] === 0x4f && tail[i + 1] === 0x67 && tail[i + 2] === 0x67 && tail[i + 3] === 0x53) {
        granule = beUint64(tail, i + 6);
        break;
      }
    }
    const rate = result.technical.sampleRate || 48000;
    if (granule && rate) result.durationMs = Math.round((granule * 1000) / rate);
  } else if (head.length >= 8 && latin1(head, 4, 8) === 'ftyp') {
    result.technical.codec = 'AAC/MP4';
    const front = await reader.read(0, 1024 * 1024);
    parseMp4(front, file.size, result);
    if (!result.durationMs && file.size > 1024 * 1024) {
      const tail = await reader.read(Math.max(0, file.size - 4 * 1024 * 1024), 4 * 1024 * 1024);
      const moov = indexOfText(tail, 'moov');
      if (moov >= 4) {
        const candidate = tail.subarray(moov - 4);
        const saved = { ...result };
        parseMp4(candidate, file.size, result);
        if (!result.durationMs) Object.assign(result, saved);
      }
    }
  } else if (head.length >= 12 && startsWith(head, 'RIFF') && startsWith(head, 'WAVE', 8)) {
    const bytes = await reader.read(0, Math.min(file.size, 4 * 1024 * 1024));
    parseWav(bytes, file.size, result);
  }
  return result;
}

const genreNames = [
  'Blues', 'Classic Rock', 'Country', 'Dance', 'Disco', 'Funk', 'Grunge', 'Hip-Hop',
  'Jazz', 'Metal', 'New Age', 'Oldies', 'Other', 'Pop', 'R&B', 'Rap', 'Reggae', 'Rock',
  'Techno', 'Industrial', 'Alternative', 'Ska', 'Death Metal', 'Pranks', 'Soundtrack',
  'Euro-Techno', 'Ambient', 'Trip-Hop', 'Vocal', 'Jazz+Funk', 'Fusion', 'Trance',
  'Classical', 'Instrumental', 'Acid', 'House', 'Game', 'Sound Clip', 'Gospel', 'Noise',
];
