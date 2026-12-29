/**
 * Browser-native client-side audio compressor (no ffmpeg or external dependencies).
 * Uses Web Audio API (decodeAudioData + OfflineAudioContext) to downsample audio
 * to speech-optimized mono PCM WAV (16 kHz standard or 8 kHz maximum compression).
 * If the compressed result is not smaller than the original file (for example,
 * an already-compact low-bitrate MP3/Opus), the original file is kept honestly.
 */
(function () {
  function encodeMonoWav(floatSamples, sampleRate) {
    const numSamples = floatSamples.length;
    const dataLength = numSamples * 2; // 16-bit PCM mono
    const buffer = new ArrayBuffer(44 + dataLength);
    const view = new DataView(buffer);

    function writeAscii(offset, str) {
      for (let i = 0; i < str.length; i++) {
        view.setUint8(offset + i, str.charCodeAt(i));
      }
    }

    writeAscii(0, 'RIFF');
    view.setUint32(4, 36 + dataLength, true);
    writeAscii(8, 'WAVE');
    writeAscii(12, 'fmt ');
    view.setUint32(16, 16, true); // PCM chunk size
    view.setUint16(20, 1, true);  // PCM format
    view.setUint16(22, 1, true);  // Mono (1 channel)
    view.setUint32(24, sampleRate, true);
    view.setUint32(28, sampleRate * 2, true); // byteRate = sampleRate * channels * 2
    view.setUint16(32, 2, true);  // blockAlign
    view.setUint16(34, 16, true); // bitsPerSample
    writeAscii(36, 'data');
    view.setUint32(40, dataLength, true);

    let offset = 44;
    for (let i = 0; i < numSamples; i++) {
      const s = Math.max(-1, Math.min(1, floatSamples[i]));
      view.setInt16(offset, s < 0 ? s * 0x8000 : s * 0x7fff, true);
      offset += 2;
    }

    return new Blob([buffer], { type: 'audio/wav' });
  }

  function replaceExtension(filename, newExt) {
    const idx = filename.lastIndexOf('.');
    const base = idx > 0 ? filename.slice(0, idx) : filename;
    return `${base}${newExt}`;
  }

  async function compressAudioFile(file, mode, onProgress) {
    if (!file || mode === 'none') {
      return {
        blob: file,
        filename: file.name,
        originalBytes: file.size,
        finalBytes: file.size,
        compressed: false,
        durationSeconds: null,
        note: 'Uploaded original file without compression.',
      };
    }

    const targetRate = mode === 'max' ? 8000 : 16000;
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    const OfflineCtx = window.OfflineAudioContext || window.webkitOfflineAudioContext;

    if (!AudioCtx || !OfflineCtx) {
      return {
        blob: file,
        filename: file.name,
        originalBytes: file.size,
        finalBytes: file.size,
        compressed: false,
        durationSeconds: null,
        note: 'Browser Web Audio API unavailable — uploading original file unchanged.',
      };
    }

    onProgress && onProgress('Decoding audio file for compression…');
    let audioCtx;
    let decoded;
    try {
      audioCtx = new AudioCtx();
      const rawBytes = await file.arrayBuffer();
      decoded = await audioCtx.decodeAudioData(rawBytes);
    } catch {
      return {
        blob: file,
        filename: file.name,
        originalBytes: file.size,
        finalBytes: file.size,
        compressed: false,
        durationSeconds: null,
        note: 'Could not decode this audio format in browser — uploading original file unchanged.',
      };
    } finally {
      if (audioCtx && typeof audioCtx.close === 'function') {
        audioCtx.close().catch(() => {});
      }
    }

    const duration = decoded.duration;
    const effectiveRate = Math.min(targetRate, decoded.sampleRate);
    const frameCount = Math.max(1, Math.ceil(duration * effectiveRate));

    onProgress && onProgress(`Resampling to ${effectiveRate / 1000} kHz mono speech format…`);
    let rendered;
    try {
      const offline = new OfflineCtx(1, frameCount, effectiveRate);
      const source = offline.createBufferSource();
      source.buffer = decoded;
      source.connect(offline.destination);
      source.start(0);
      rendered = await offline.startRendering();
    } catch {
      return {
        blob: file,
        filename: file.name,
        originalBytes: file.size,
        finalBytes: file.size,
        compressed: false,
        durationSeconds: Math.round(duration * 100) / 100,
        note: 'Audio file is too long to re-encode in browser memory — uploading original file unchanged.',
      };
    }

    onProgress && onProgress('Encoding compact audio…');
    const wavBlob = encodeMonoWav(rendered.getChannelData(0), effectiveRate);

    if (wavBlob.size >= file.size) {
      return {
        blob: file,
        filename: file.name,
        originalBytes: file.size,
        finalBytes: file.size,
        compressed: false,
        durationSeconds: Math.round(duration * 100) / 100,
        note: `Original file is already smaller than ${effectiveRate / 1000} kHz mono WAV — kept original to avoid increasing size.`,
      };
    }

    const pct = Math.round(((file.size - wavBlob.size) / file.size) * 100);
    return {
      blob: wavBlob,
      filename: replaceExtension(file.name, `-compressed-${effectiveRate / 1000}k.wav`),
      originalBytes: file.size,
      finalBytes: wavBlob.size,
      compressed: true,
      durationSeconds: Math.round(duration * 100) / 100,
      note: `Compressed ${pct}% (${UI.formatBytes(file.size)} → ${UI.formatBytes(wavBlob.size)}) at ${effectiveRate / 1000} kHz mono.`,
    };
  }

  window.AudioCompressor = { compressAudioFile };
})();
