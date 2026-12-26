let activeAudio: HTMLAudioElement | null = null;

export function stopJudgeAudio(): void {
  if (activeAudio) {
    activeAudio.pause();
    activeAudio.currentTime = 0;
    activeAudio = null;
  }
}

export function playBase64Audio(
  audioBase64: string,
  mimeType = 'audio/wav',
  callbacks?: { onStart?: () => void; onEnd?: () => void; onError?: (err: string) => void }
): void {
  stopJudgeAudio();
  if (!audioBase64) {
    callbacks?.onEnd?.();
    return;
  }

  const audio = new Audio(`data:${mimeType};base64,${audioBase64}`);
  activeAudio = audio;

  audio.onended = () => {
    if (activeAudio === audio) {
      activeAudio = null;
    }
    callbacks?.onEnd?.();
  };

  audio.onerror = () => {
    if (activeAudio === audio) {
      activeAudio = null;
    }
    callbacks?.onError?.('Unable to decode prosecutor audio');
    callbacks?.onEnd?.();
  };

  callbacks?.onStart?.();
  void audio.play().catch(() => {
    if (activeAudio === audio) {
      activeAudio = null;
    }
    callbacks?.onEnd?.();
  });
}
