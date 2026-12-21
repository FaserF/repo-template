/**
 * Client-side APK/XAPK/ZIP inspector (zero upload).
 * Parses the ZIP End of Central Directory (EOCD) and Central Directory entries.
 */
(function (global) {
  "use strict";

  const EOCD_SIG = 0x06054b50;
  const CD_SIG = 0x02014b50;

  function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes < 0) return "0 B";
    if (bytes < 1024) return `${bytes} B`;
    const units = ["KB", "MB", "GB"];
    let val = bytes / 1024;
    let i = 0;
    while (val >= 1024 && i < units.length - 1) {
      val /= 1024;
      i += 1;
    }
    return `${val.toFixed(1)} ${units[i]}`;
  }

  function findEocdOffset(view) {
    const minOff = Math.max(0, view.byteLength - 65557);
    for (let i = view.byteLength - 22; i >= minOff; i -= 1) {
      if (view.getUint32(i, true) === EOCD_SIG) return i;
    }
    return -1;
  }

  async function inspectApkFile(file) {
    const buf = await file.arrayBuffer();
    const view = new DataView(buf);
    const eocd = findEocdOffset(view);
    if (eocd < 0) {
      throw new Error("Not a valid ZIP/APK archive (EOCD marker not found).");
    }

    const totalEntries = view.getUint16(eocd + 10, true);
    const cdSize = view.getUint32(eocd + 12, true);
    const cdOffset = view.getUint32(eocd + 16, true);
    const decoder = new TextDecoder("utf-8");
    const abis = new Set();
    const signatures = [];
    const nestedApks = [];
    let dexCount = 0;
    let hasManifest = false;
    let hasResources = false;
    let cursor = cdOffset;
    const end = Math.min(view.byteLength, cdOffset + cdSize);

    while (cursor + 46 <= end && view.getUint32(cursor, true) === CD_SIG) {
      const nameLen = view.getUint16(cursor + 28, true);
      const extraLen = view.getUint16(cursor + 30, true);
      const commentLen = view.getUint16(cursor + 32, true);
      const nameStart = cursor + 46;
      const nameEnd = nameStart + nameLen;
      if (nameEnd > view.byteLength) break;
      const name = decoder.decode(new Uint8Array(buf, nameStart, nameLen));

      if (name === "AndroidManifest.xml") hasManifest = true;
      if (name === "resources.arsc") hasResources = true;
      if (/^classes\d*\.dex$/i.test(name)) dexCount += 1;
      if (name.startsWith("lib/")) {
        const parts = name.split("/");
        if (parts.length >= 3 && parts[1]) abis.add(parts[1]);
      }
      if (/^META-INF\/.+\.(RSA|DSA|EC|SF)$/i.test(name)) signatures.push(name);
      if (name.toLowerCase().endsWith(".apk")) nestedApks.push(name);

      cursor = nameEnd + extraLen + commentLen;
    }

    return {
      fileName: file.name,
      fileSize: formatBytes(file.size),
      entryCount: totalEntries,
      hasManifest,
      hasResources,
      dexCount,
      abis: Array.from(abis).sort(),
      signatures,
      nestedApks,
    };
  }

  global.AutoMorphInspector = { inspectApkFile, formatBytes };
})(window);
