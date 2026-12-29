/**
 * Real browser MediaRecorder audio capture utility.
 * Properly checks browser support, requests microphone permission, handles denials,
 * interruptions (track ended), pause/resume/stop, and elapsed duration tracking.
 * Never fakes recording state when microphone access fails.
 */
(function () {
  // 32 kbps mono Opus/WebM keeps speech crisp while shrinking 1 hour of audio to ~14 MB
  const TARGET_AUDIO_BITS_PER_SECOND = 32000;

  function pickSupportedMimeType() {
    if (typeof MediaRecorder === 'undefined' || !MediaRecorder.isTypeSupported) {
      return '';
    }
    const candidates = [
      'audio/webm;codecs=opus',
      'audio/ogg;codecs=opus',
      'audio/webm',
      'audio/mp4',
    ];
    for (const type of candidates) {
      if (MediaRecorder.isTypeSupported(type)) return type;
    }
    return '';
  }

  class MeetingRecorder {
    constructor(callbacks = {}) {
      this.onStateChange = callbacks.onStateChange || (() => {});
      this.onTick = callbacks.onTick || (() => {});
      this.onError = callbacks.onError || (() => {});
      this.onComplete = callbacks.onComplete || (() => {});

      this.stream = null;
      this.mediaRecorder = null;
      this.chunks = [];
      this.state = 'idle'; // idle | requesting | recording | paused | stopped
      this.elapsedMs = 0;
      this.segmentStartMs = 0;
      this.timer = null;
      this.mimeType = '';
      this.wasInterrupted = false;
    }

    static isSupported() {
      return Boolean(
        navigator.mediaDevices &&
        typeof navigator.mediaDevices.getUserMedia === 'function' &&
        typeof MediaRecorder !== 'undefined'
      );
    }

    setState(next) {
      this.state = next;
      this.onStateChange(next);
    }

    async start() {
      if (!MeetingRecorder.isSupported()) {
        this.onError('This browser does not support audio recording. Use Chrome, Edge, or Firefox over HTTPS/localhost, or upload an audio file instead.');
        return false;
      }

      if (this.state === 'recording' || this.state === 'paused') {
        return false;
      }

      this.chunks = [];
      this.elapsedMs = 0;
      this.wasInterrupted = false;
      this.setState('requesting');

      try {
        this.stream = await navigator.mediaDevices.getUserMedia({
          audio: {
            channelCount: 1,
            sampleRate: 16000,
            echoCancellation: true,
            noiseSuppression: true,
            autoGainControl: true,
          },
        });
      } catch (err) {
        this.setState('idle');
        if (err && (err.name === 'NotAllowedError' || err.name === 'PermissionDeniedError')) {
          this.onError('Microphone permission was denied. Allow microphone access in your browser site settings and try again, or upload an existing audio file.');
        } else if (err && (err.name === 'NotFoundError' || err.name === 'DevicesNotFoundError')) {
          this.onError('No microphone device was found. Connect a microphone or upload an existing audio file.');
        } else {
          this.onError('Could not access the microphone: ' + (err && err.message ? err.message : 'Unknown error.'));
        }
        return false;
      }

      const audioTracks = this.stream.getAudioTracks();
      if (audioTracks.length === 0) {
        this.releaseStream();
        this.setState('idle');
        this.onError('Microphone stream contains no active audio track.');
        return false;
      }

      // Detect unexpected microphone disconnect / interruption
      audioTracks[0].addEventListener('ended', () => {
        if (this.mediaRecorder && (this.mediaRecorder.state === 'recording' || this.mediaRecorder.state === 'paused')) {
          this.wasInterrupted = true;
          this.onError('Recording was interrupted because the microphone stopped unexpectedly. Preserving captured audio.');
          this.stop();
        }
      });

      this.mimeType = pickSupportedMimeType();
      this.bitrateApplied = false;
      try {
        const opts = this.mimeType
          ? { mimeType: this.mimeType, audioBitsPerSecond: TARGET_AUDIO_BITS_PER_SECOND }
          : { audioBitsPerSecond: TARGET_AUDIO_BITS_PER_SECOND };
        this.mediaRecorder = new MediaRecorder(this.stream, opts);
        this.bitrateApplied = true;
      } catch {
        try {
          this.mediaRecorder = this.mimeType
            ? new MediaRecorder(this.stream, { mimeType: this.mimeType })
            : new MediaRecorder(this.stream);
        } catch (err) {
          this.releaseStream();
          this.setState('idle');
          this.onError('Failed to initialize audio recorder: ' + (err && err.message ? err.message : 'Unsupported browser configuration.'));
          return false;
        }
      }

      this.mediaRecorder.addEventListener('dataavailable', (event) => {
        if (event.data && event.data.size > 0) {
          this.chunks.push(event.data);
        }
      });

      this.mediaRecorder.addEventListener('error', (event) => {
        const msg = event && event.error && event.error.message ? event.error.message : 'Unexpected recording error.';
        this.onError('Recording error: ' + msg);
        this.stop();
      });

      this.mediaRecorder.addEventListener('stop', () => {
        this.stopTimer();
        if (this.state === 'recording') {
          this.elapsedMs += Date.now() - this.segmentStartMs;
        }
        this.releaseStream();
        const finalMime = this.mediaRecorder && this.mediaRecorder.mimeType ? this.mediaRecorder.mimeType : (this.mimeType || 'audio/webm');
        const blob = new Blob(this.chunks, { type: finalMime });
        this.setState('stopped');

        if (blob.size < 64) {
          this.onError('The recording is empty or too short to save. Please try recording again.');
          return;
        }

        const ext = finalMime.includes('ogg') ? '.ogg' : finalMime.includes('mp4') ? '.m4a' : '.webm';
        const durationSeconds = Math.round((this.elapsedMs / 1000) * 100) / 100;
        // Estimate equivalent uncompressed 48 kHz 16-bit stereo PCM WAV size for honest savings note
        const estimatedRawBytes = Math.round(durationSeconds * 48000 * 2 * 2);
        this.onComplete({
          blob,
          mimeType: finalMime,
          durationSeconds,
          sizeBytes: blob.size,
          estimatedRawBytes,
          autoCompressed: this.bitrateApplied,
          targetBitrateBps: TARGET_AUDIO_BITS_PER_SECOND,
          extension: ext,
          interrupted: this.wasInterrupted,
        });
      });

      this.segmentStartMs = Date.now();
      this.mediaRecorder.start(1000); // Emit chunks every second for safety
      this.setState('recording');
      this.startTimer();
      return true;
    }

    pause() {
      if (this.mediaRecorder && this.mediaRecorder.state === 'recording') {
        this.mediaRecorder.pause();
        this.elapsedMs += Date.now() - this.segmentStartMs;
        this.stopTimer();
        this.setState('paused');
      }
    }

    resume() {
      if (this.mediaRecorder && this.mediaRecorder.state === 'paused') {
        this.segmentStartMs = Date.now();
        this.mediaRecorder.resume();
        this.startTimer();
        this.setState('recording');
      }
    }

    stop() {
      if (this.mediaRecorder && (this.mediaRecorder.state === 'recording' || this.mediaRecorder.state === 'paused')) {
        try {
          this.mediaRecorder.stop();
        } catch {
          this.releaseStream();
          this.stopTimer();
          this.setState('idle');
        }
      }
    }

    reset() {
      this.stopTimer();
      this.releaseStream();
      this.chunks = [];
      this.elapsedMs = 0;
      this.wasInterrupted = false;
      this.setState('idle');
      this.onTick(0);
    }

    startTimer() {
      this.stopTimer();
      this.timer = setInterval(() => {
        const current = this.state === 'recording'
          ? this.elapsedMs + (Date.now() - this.segmentStartMs)
          : this.elapsedMs;
        this.onTick(current);
      }, 250);
    }

    stopTimer() {
      if (this.timer) {
        clearInterval(this.timer);
        this.timer = null;
      }
    }

    releaseStream() {
      if (this.stream) {
        this.stream.getTracks().forEach((t) => t.stop());
        this.stream = null;
      }
    }
  }

  window.MeetingRecorder = MeetingRecorder;
})();
