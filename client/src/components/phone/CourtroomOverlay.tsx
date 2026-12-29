import { useEffect, useRef, useState } from 'react';
import {
  ArrowRight,
  CheckCircle2,
  Clock,
  Footprints,
  Gavel,
  Loader2,
  Lock,
  Mic,
  RotateCcw,
  Scissors,
  Send,
  ShieldAlert,
  Square,
  Ticket,
  Volume2,
  X,
} from 'lucide-react';
import type {
  DefenseResponse,
  GuardrailSummary,
  InterceptResponse,
  PersonaId,
  TrimmedCartSummary,
  TtsResult,
} from '../../types';
import { playBase64Audio, stopJudgeAudio } from '../../utils/audio';

interface CourtroomOverlayProps {
  intercept: InterceptResponse;
  defense: DefenseResponse | null;
  trimmedCart: TrimmedCartSummary | null;
  guardrail: GuardrailSummary | null;
  persona: PersonaId;
  openingPersona: PersonaId;
  defensePersona: PersonaId | null;
  languageCode: string;
  unlockSecondsLeft: number | null;
  isUnlockExpired: boolean;
  isSubmitting: boolean;
  onClose: () => void;
  onRestartTrial: () => void;
  onCompletePayment: (amountInr: number) => void;
  onCompleteWalkout: (caseId: string, stepsCompleted: number) => Promise<void>;
  onSubmitTextDefense: (text: string, useCheatPass?: boolean) => Promise<void>;
  onSubmitVoiceDefense: (audioBlob: Blob, filename: string) => Promise<void>;
}

const QUICK_DEFENSE_CHIPS: Array<{ label: string; text: string }> = [
  { label: 'Fridge khali hai', text: 'Fridge sach mein khali hai, simple dinner hai' },
  { label: 'Office stress hai', text: 'Office ka bahut stress hai, deadline se thak gaya' },
  { label: 'Trim junk add-ons', text: 'Dessert aur junk hata ke sirf essentials rakhta hoon' },
];

function personaTitle(persona: PersonaId): string {
  switch (persona) {
    case 'dadaji':
      return 'Strict Dadaji';
    case 'maa':
      return 'Indian Mom (Maa)';
    case 'gymbro':
      return 'Gym & Macro Coach';
    case 'bestie':
      return 'Sarcastic Bestie';
    case 'coach':
      return 'Walk-Out Coach';
    default:
      return 'Forensic CA Didi';
  }
}

export function CourtroomOverlay({
  intercept,
  defense,
  trimmedCart,
  guardrail,
  persona,
  openingPersona,
  defensePersona,
  languageCode,
  unlockSecondsLeft,
  isUnlockExpired,
  isSubmitting,
  onClose,
  onRestartTrial,
  onCompletePayment,
  onCompleteWalkout,
  onSubmitTextDefense,
  onSubmitVoiceDefense,
}: CourtroomOverlayProps) {
  const defenseWindow = intercept.defenseWindowSeconds || 100;
  const [secondsLeft, setSecondsLeft] = useState(defenseWindow);
  const [typedExcuse, setTypedExcuse] = useState('');
  const [isRecording, setIsRecording] = useState(false);
  const [recordSeconds, setRecordSeconds] = useState(0);
  const [micError, setMicError] = useState<string | null>(null);
  const [isSpeaking, setIsSpeaking] = useState(false);
  const [walkSteps, setWalkSteps] = useState(0);

  const mediaRecorderRef = useRef<MediaRecorder | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const chunksRef = useRef<Blob[]>([]);
  const recordTimerRef = useRef<number | null>(null);
  const walkoutSyncedCaseRef = useRef<string | null>(null);

  const activeAudio: TtsResult = defense ? defense.judgeAudio : intercept.prosecutorAudio;
  const activeSpeech = defense
    ? defense.judgeDialogue.content
    : intercept.prosecutorDialogue.content;
  const activePrism = defense ? defense.prism : intercept.prism;

  const dailyStepGoal =
    defense?.dailyStepGoal ?? intercept.fitbit.dailyStepGoal ?? 8000;
  const requiredWalkSteps =
    defense?.requiredWalkSteps && defense.requiredWalkSteps > 0
      ? defense.requiredWalkSteps
      : Math.max(0, dailyStepGoal - intercept.fitbit.stepsToday);

  // Reset walk steps whenever a new case starts (keep full steps if already unlocked via walkout)
  useEffect(() => {
    if (defense?.verdictSubType === 'WALKOUT_COMPLETED') {
      setWalkSteps(Math.max(1, requiredWalkSteps));
    } else {
      setWalkSteps(0);
      walkoutSyncedCaseRef.current = null;
    }
  }, [intercept.caseId, defense?.verdictCode]);

  const rawImpulsePct = defense
    ? defense.finalImpulsePercent
    : Math.min(98, Math.max(12, Math.round(intercept.prism.emotionalImpulseProbability * 100)));

  const walkResetCompleted =
    (defense?.verdictCode === 'WALKOUT_RESET' &&
      (requiredWalkSteps === 0 || walkSteps >= requiredWalkSteps)) ||
    defense?.verdictSubType === 'WALKOUT_COMPLETED';

  // Persist Fitbit daily-goal walk completion to H2 & unlock checkout across both Overlay and Cart screen
  useEffect(() => {
    if (
      defense?.verdictCode === 'WALKOUT_RESET' &&
      (requiredWalkSteps === 0 || walkSteps >= requiredWalkSteps) &&
      !defense.checkoutUnlocked &&
      walkoutSyncedCaseRef.current !== intercept.caseId
    ) {
      walkoutSyncedCaseRef.current = intercept.caseId;
      void onCompleteWalkout(intercept.caseId, Math.max(walkSteps, requiredWalkSteps));
    }
  }, [
    defense?.verdictCode,
    defense?.checkoutUnlocked,
    walkSteps,
    requiredWalkSteps,
    intercept.caseId,
    onCompleteWalkout,
  ]);

  const impulsePct = walkResetCompleted ? 21 : rawImpulsePct;

  const isLowCravingUnder30 = impulsePct < 30;
  const isCheckoutUnlocked = Boolean(defense?.checkoutUnlocked);
  const canProceedToPayment =
    (isLowCravingUnder30 && !isUnlockExpired) || (isCheckoutUnlocked && !isUnlockExpired);
  const payableAmount = trimmedCart
    ? trimmedCart.trimmedTotalInr
    : defense?.trimmedCart
    ? defense.trimmedCart.trimmedTotalInr
    : intercept.cartTotalInr;
  const activeUnlockTotal = defense?.unlockSeconds || 90;
  const displayedUnlockSeconds = unlockSecondsLeft ?? activeUnlockTotal;

  const meterLabel = walkResetCompleted
    ? 'CRAVING DROPPED'
    : defense
    ? defense.verdictSubType.replace(/_/g, ' ')
    : impulsePct >= 65
    ? 'HIGH RISK LOCKED'
    : impulsePct >= 30
    ? 'UNDER REVIEW'
    : 'LOW CRAVING (<30%)';

  // 100-second courtroom countdown ring
  useEffect(() => {
    setSecondsLeft(defenseWindow);
    const id = window.setInterval(() => {
      setSecondsLeft((prev) => (prev <= 1 ? 0 : prev - 1));
    }, 1000);
    return () => window.clearInterval(id);
  }, [intercept.caseId, defenseWindow]);

  // Auto-play Bulbul v4 Flash audio on new indictment or verdict
  useEffect(() => {
    if (!activeAudio?.audioBase64) return;
    playBase64Audio(activeAudio.audioBase64, activeAudio.mimeType || 'audio/wav', {
      onStart: () => setIsSpeaking(true),
      onEnd: () => setIsSpeaking(false),
    });
    return () => {
      stopJudgeAudio();
      setIsSpeaking(false);
    };
  }, [activeAudio?.requestId, activeAudio?.audioBase64, activeAudio?.mimeType]);

  // Clean up mic stream on unmount
  useEffect(() => {
    return () => {
      if (recordTimerRef.current) window.clearInterval(recordTimerRef.current);
      mediaStreamRef.current?.getTracks().forEach((t) => t.stop());
    };
  }, []);

  const handleReplayAudio = () => {
    if (!activeAudio?.audioBase64) return;
    playBase64Audio(activeAudio.audioBase64, activeAudio.mimeType || 'audio/wav', {
      onStart: () => setIsSpeaking(true),
      onEnd: () => setIsSpeaking(false),
    });
  };

  const handleCompleteNow = () => {
    stopJudgeAudio();
    setIsSpeaking(false);
    onCompletePayment(payableAmount);
  };

  const startVoiceRecording = async () => {
    setMicError(null);
    stopJudgeAudio();
    setIsSpeaking(false);

    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      setMicError('Browser microphone is unavailable here. Use the text defense input below.');
      return;
    }

    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      mediaStreamRef.current = stream;

      const preferredTypes = [
        'audio/webm;codecs=opus',
        'audio/webm',
        'audio/ogg;codecs=opus',
        'audio/mp4',
      ];
      const chosenMime = preferredTypes.find((type) => MediaRecorder.isTypeSupported(type));
      const recorder = chosenMime
        ? new MediaRecorder(stream, { mimeType: chosenMime })
        : new MediaRecorder(stream);

      chunksRef.current = [];
      recorder.ondataavailable = (event) => {
        if (event.data && event.data.size > 0) {
          chunksRef.current.push(event.data);
        }
      };

      recorder.onstop = () => {
        if (recordTimerRef.current) {
          window.clearInterval(recordTimerRef.current);
          recordTimerRef.current = null;
        }
        stream.getTracks().forEach((t) => t.stop());
        mediaStreamRef.current = null;
        setIsRecording(false);

        const mime = recorder.mimeType || 'audio/webm';
        const ext = mime.includes('ogg') ? 'ogg' : mime.includes('mp4') ? 'm4a' : 'webm';
        const blob = new Blob(chunksRef.current, { type: mime });
        if (blob.size > 0) {
          void onSubmitVoiceDefense(blob, `defense.${ext}`);
        } else {
          setMicError('Recording was empty—speak for at least 1 second and try again.');
        }
      };

      mediaRecorderRef.current = recorder;
      recorder.start();
      setIsRecording(true);
      setRecordSeconds(0);
      recordTimerRef.current = window.setInterval(() => {
        setRecordSeconds((s) => s + 1);
      }, 1000);
    } catch {
      setMicError('Microphone permission denied. Allow mic access or type/tap a defense below.');
    }
  };

  const stopVoiceRecording = () => {
    if (mediaRecorderRef.current && mediaRecorderRef.current.state !== 'inactive') {
      mediaRecorderRef.current.stop();
    }
  };

  const isCravingLocked = defense?.verdictCode === 'CRAVING_LOCK';
  const isWindowExpired = secondsLeft === 0 && !canProceedToPayment;
  const inputsDisabled = isSubmitting || isRecording || isCravingLocked || isWindowExpired;
  const showDefenseDock = !canProceedToPayment || (intercept.cheatPassEligible && !defense);
  const displayedPersona: PersonaId = defense ? (defensePersona ?? persona) : openingPersona;

  const handleTextFormSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const cleaned = typedExcuse.trim();
    if (!cleaned || inputsDisabled) return;
    setTypedExcuse('');
    void onSubmitTextDefense(cleaned, false);
  };

  // SVG countdown ring geometry (switches to live 90s unlock countdown once checkout unlocks)
  const ringRadius = 17;
  const ringCircumference = 2 * Math.PI * ringRadius;
  const isShowingUnlockRing = isCheckoutUnlocked;
  const activeRingTotal = isShowingUnlockRing ? activeUnlockTotal : defenseWindow;
  const activeRingSeconds = isShowingUnlockRing ? displayedUnlockSeconds : secondsLeft;
  const ringRatio = activeRingTotal > 0 ? activeRingSeconds / activeRingTotal : 0;
  const ringDashOffset = ringCircumference * (1 - Math.max(0, Math.min(1, ringRatio)));
  const ringStrokeColor = isShowingUnlockRing
    ? activeRingSeconds <= 5
      ? '#e11d48'
      : activeRingSeconds <= 15
      ? '#d97706'
      : '#059669'
    : secondsLeft <= 15
    ? '#e11d48'
    : secondsLeft <= 35
    ? '#d97706'
    : '#4f46e5';

  const meterColor =
    impulsePct < 30
      ? {
          text: 'text-emerald-700',
          bar: 'bg-emerald-500',
          cardBorder: 'border-emerald-300 bg-emerald-50/50',
        }
      : impulsePct <= 65
      ? {
          text: 'text-amber-700',
          bar: 'bg-amber-500',
          cardBorder: 'border-amber-200 bg-white',
        }
      : {
          text: 'text-rose-700',
          bar: 'bg-rose-500',
          cardBorder: 'border-rose-200 bg-white',
        };

  const passesLeft =
    guardrail?.weeklyCheatPassesRemaining ?? intercept.guardrailState.weeklyCheatPassesRemaining;
  const passLimit =
    guardrail?.weeklyCheatPassLimit ?? intercept.guardrailState.weeklyCheatPassLimit;

  return (
    <div className="absolute inset-0 z-20 bg-white/98 backdrop-blur-md flex flex-col animate-sheet-up">
      {/* Overlay Header with 100s SVG Countdown Ring */}
      <div className="px-3.5 pt-3 pb-2.5 border-b border-slate-200 bg-slate-50/80 flex items-center justify-between gap-2 shrink-0">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="relative w-10 h-10 flex items-center justify-center shrink-0">
            <svg className="w-10 h-10 -rotate-90" viewBox="0 0 42 42">
              <circle
                cx="21"
                cy="21"
                r={ringRadius}
                fill="none"
                stroke="#e2e8f0"
                strokeWidth="3.2"
              />
              <circle
                cx="21"
                cy="21"
                r={ringRadius}
                fill="none"
                stroke={ringStrokeColor}
                strokeWidth="3.2"
                strokeLinecap="round"
                strokeDasharray={ringCircumference}
                strokeDashoffset={ringDashOffset}
                className="transition-all duration-500"
              />
            </svg>
            <span className="absolute font-mono font-bold text-[10px] text-slate-800">
              {activeRingSeconds}s
            </span>
          </div>
          <div className="min-w-0">
            <div className="text-xs font-extrabold uppercase tracking-wider text-slate-900 flex items-center gap-1.5">
              <Gavel className="w-3.5 h-3.5 text-indigo-600 shrink-0" />
              <span className="truncate">
                {isShowingUnlockRing
                  ? isUnlockExpired
                    ? 'Unlock Window Expired'
                    : 'Checkout Unlocked'
                  : 'ImpulseCourt Trial'}
              </span>
            </div>
            <div className="text-[11px] text-slate-500 truncate">
              {intercept.appName} • ₹{payableAmount} • {intercept.caseId}
            </div>
          </div>
        </div>

        <button
          type="button"
          onClick={() => {
            stopJudgeAudio();
            onClose();
          }}
          aria-label="Close courtroom overlay"
          className="p-1.5 rounded-lg border border-slate-200 bg-white text-slate-500 hover:text-slate-800 hover:bg-slate-100 transition cursor-pointer"
        >
          <X className="w-4 h-4" />
        </button>
      </div>

      {/* Scrollable Middle Area: Prism Meter + Direct <30% Pay Button + Bulbul Voice Bubble + Verdict */}
      <div className="flex-1 overflow-y-auto phone-scroll p-3 space-y-2.5">
        {/* Live Sarvam Prism Craving Meter */}
        <div className={`p-3 rounded-xl border space-y-2 shadow-2xs ${meterColor.cardBorder}`}>
          <div className="flex flex-wrap items-center justify-between text-[11px] gap-x-2 gap-y-1">
            <span className="font-bold text-slate-700 flex items-center gap-1 flex-wrap">
              <span>Sarvam Prism Craving Meter</span>
              <span className="font-mono font-normal text-slate-500">
                ({activePrism.latencyMs}ms)
              </span>
            </span>
            <span className={`font-mono font-extrabold text-xs shrink-0 ${meterColor.text}`}>
              {impulsePct}% {meterLabel}
            </span>
          </div>
          <div className="w-full h-2.5 rounded-full bg-slate-200/80 overflow-hidden">
            <div
              className={`h-full transition-all duration-500 ${meterColor.bar}`}
              style={{ width: `${impulsePct}%` }}
            />
          </div>
          <div className="flex flex-wrap gap-1 pt-0.5 text-[10px] font-mono text-slate-600">
            <span className="px-1.5 py-0.5 rounded bg-white border border-slate-200">
              Sleep {intercept.fitbit.sleepHours.toFixed(1)}h
            </span>
            <span className="px-1.5 py-0.5 rounded bg-white border border-slate-200">
              Stress {intercept.fitbit.hrvStressScore}/100
            </span>
            <span className="px-1.5 py-0.5 rounded bg-white border border-slate-200">
              Receipts: {intercept.crossAppEvidence.length}
            </span>
          </div>

          {/* DIRECT PAYMENT BUTTON WHENEVER CRAVING METER < 30% OR CHECKOUT UNLOCKED */}
          {canProceedToPayment && (
            <div className="pt-1.5">
              <button
                type="button"
                onClick={handleCompleteNow}
                className="w-full py-2.5 px-3 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white font-bold text-xs flex items-center justify-between shadow-sm transition cursor-pointer"
              >
                <span className="flex items-center gap-1.5">
                  <CheckCircle2 className="w-4 h-4 shrink-0" />
                  {isCheckoutUnlocked
                    ? `Checkout Unlocked (${displayedUnlockSeconds}s) — Pay ₹${payableAmount} Now`
                    : `Craving < 30% (${impulsePct}%) — Proceed & Pay ₹${payableAmount}`}
                </span>
                <ArrowRight className="w-4 h-4 shrink-0" />
              </button>
            </div>
          )}

          {isUnlockExpired && (
            <div className="pt-1.5">
              <div className="p-2 rounded-xl bg-rose-50 border border-rose-200 flex items-center justify-between gap-2 text-[11px] text-rose-800">
                <span className="font-bold flex items-center gap-1.5">
                  <Clock className="w-3.5 h-3.5 text-rose-600 shrink-0" />
                  90s Unlock Window Expired — Checkout Re-Locked
                </span>
                <button
                  type="button"
                  onClick={onRestartTrial}
                  className="px-2.5 py-1 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white font-bold flex items-center gap-1 shrink-0 cursor-pointer"
                >
                  <RotateCcw className="w-3 h-3" />
                  Restart Trial
                </button>
              </div>
            </div>
          )}
        </div>

        {/* Bulbul v4 Flash Prosecutor Speech Bubble */}
        <div className="p-3 rounded-xl bg-indigo-50/70 border border-indigo-200 space-y-2">
          <div className="flex items-center justify-between gap-2 text-[11px]">
            <div className="flex flex-wrap items-center gap-1.5 min-w-0">
              <span className="font-bold text-indigo-800">
                {personaTitle(displayedPersona)} • Bulbul v4 ({activeAudio.executionMode})
              </span>
              {displayedPersona !== persona && (
                <span className="text-[10px] px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 border border-amber-200 font-semibold">
                  Next turn: {personaTitle(persona)}
                </span>
              )}
            </div>
            <div className="flex items-center gap-2 shrink-0">
              {isSpeaking && (
                <div
                  className="flex items-center gap-0.5 h-3.5"
                  aria-label="Playing prosecutor audio"
                >
                  <span className="w-0.5 h-3 bg-indigo-600 rounded wave-bar" />
                  <span
                    className="w-0.5 h-3.5 bg-indigo-600 rounded wave-bar"
                    style={{ animationDelay: '0.15s' }}
                  />
                  <span
                    className="w-0.5 h-2.5 bg-indigo-600 rounded wave-bar"
                    style={{ animationDelay: '0.3s' }}
                  />
                  <span
                    className="w-0.5 h-3.5 bg-indigo-600 rounded wave-bar"
                    style={{ animationDelay: '0.45s' }}
                  />
                </div>
              )}
              <button
                type="button"
                onClick={handleReplayAudio}
                className="px-2 py-0.5 rounded-md bg-white hover:bg-indigo-100 border border-indigo-200 text-indigo-700 font-semibold flex items-center gap-1 transition cursor-pointer"
              >
                <Volume2 className="w-3 h-3" />
                Play
              </button>
            </div>
          </div>

          <p className="text-xs leading-relaxed text-slate-800 font-medium">{activeSpeech}</p>

          {defense && (
            <div className="pt-1.5 border-t border-indigo-200/70 text-[11px] text-slate-600 flex items-center justify-between gap-2">
              <span className="truncate">
                <strong className="text-slate-700">
                  {defense.defenseSource === 'VOICE' ? 'Saaras v4 STT:' : 'Your Defense:'}
                </strong>{' '}
                &ldquo;{defense.defenseTranscript}&rdquo;
              </span>
              {defense.stt && (
                <span className="font-mono text-[10px] text-indigo-700 shrink-0">
                  {defense.stt.latencyMs}ms
                </span>
              )}
            </div>
          )}
        </div>

        {/* Verdict Cards (including interactive Fitbit daily-goal walk slider) */}
        {defense && (
          <VerdictCard
            defense={defense}
            initialStress={intercept.fitbit.hrvStressScore}
            stepsToday={intercept.fitbit.stepsToday}
            dailyStepGoal={dailyStepGoal}
            requiredSteps={requiredWalkSteps}
            walkSteps={walkSteps}
            unlockSecondsLeft={unlockSecondsLeft}
            isUnlockExpired={isUnlockExpired}
            onChangeWalkSteps={setWalkSteps}
          />
        )}

        {micError && (
          <div className="p-2 rounded-lg bg-rose-50 border border-rose-200 text-[11px] text-rose-700">
            {micError}
          </div>
        )}
      </div>

      {/* Bottom Interactive Defense Dock */}
      {showDefenseDock && (
        <div className="p-3 border-t border-slate-200 bg-slate-50 space-y-2 shrink-0">
          {isWindowExpired && (
            <div className="p-2 rounded-xl bg-rose-50 border border-rose-200 flex items-center justify-between gap-2 text-[11px] text-rose-800">
              <span className="font-bold flex items-center gap-1.5">
                <Clock className="w-3.5 h-3.5 text-rose-600 shrink-0" />
                Defense Window Expired — Checkout Paused
              </span>
              <button
                type="button"
                onClick={onRestartTrial}
                className="px-2.5 py-1 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white font-bold flex items-center gap-1 shrink-0 cursor-pointer"
              >
                <RotateCcw className="w-3 h-3" />
                Restart Trial
              </button>
            </div>
          )}

          {isCravingLocked && !isWindowExpired && (
            <div className="p-2 rounded-xl bg-rose-50 border border-rose-200 flex items-center gap-1.5 text-[11px] text-rose-800 font-semibold">
              <Lock className="w-3.5 h-3.5 text-rose-600 shrink-0" />
              <span>
                Locked for {defense?.cooldownMinutes ?? 45} min — Mic &amp; text defenses disabled.
                {passesLeft > 0
                  ? ' Use Weekly Cheat Pass below or wait out cooldown.'
                  : ' Wait out cooldown until Monday reset.'}
              </span>
            </div>
          )}

          {/* Quick Defense Chips */}
          {!isCravingLocked && !isWindowExpired && (
            <div className="flex flex-wrap gap-1">
              {QUICK_DEFENSE_CHIPS.map((chip) => (
                <button
                  key={chip.label}
                  type="button"
                  disabled={inputsDisabled}
                  onClick={() => void onSubmitTextDefense(chip.text, false)}
                  className="px-2 py-1 rounded-lg bg-white hover:bg-indigo-50 border border-slate-200 hover:border-indigo-300 text-[10px] font-semibold text-slate-700 hover:text-indigo-700 disabled:opacity-45 transition cursor-pointer"
                >
                  {chip.label}
                </button>
              ))}
            </div>
          )}

          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={isSubmitting || isCravingLocked || isWindowExpired}
              onClick={isRecording ? stopVoiceRecording : () => void startVoiceRecording()}
              className={`flex-1 py-2.5 px-3 rounded-xl font-bold text-xs flex items-center justify-center gap-2 transition cursor-pointer disabled:opacity-50 ${
                isRecording
                  ? 'bg-rose-600 hover:bg-rose-700 text-white animate-mic-ripple'
                  : 'bg-indigo-600 hover:bg-indigo-700 text-white shadow-xs'
              }`}
            >
              {isSubmitting ? (
                <>
                  <Loader2 className="w-4 h-4 animate-spin" />
                  Running Saaras → Prism → 105B → Bulbul...
                </>
              ) : isRecording ? (
                <>
                  <Square className="w-3.5 h-3.5 fill-current" />
                  Stop &amp; Send Voice ({recordSeconds}s • Saaras v4)
                </>
              ) : (
                <>
                  <Mic className="w-4 h-4" />
                  Argue via Mic (Saaras v4 {languageCode})
                </>
              )}
            </button>
          </div>

          {/* Typed Defense Input */}
          <form onSubmit={handleTextFormSubmit} className="flex items-center gap-1.5">
            <input
              id="defense-text-input"
              name="defenseText"
              type="text"
              value={typedExcuse}
              onChange={(e) => setTypedExcuse(e.target.value)}
              disabled={inputsDisabled}
              placeholder={
                isCravingLocked
                  ? 'Locked for 45 min...'
                  : isWindowExpired
                  ? 'Window expired — tap Restart Trial'
                  : 'Or type your defense...'
              }
              className="flex-1 min-w-0 px-2.5 py-1.5 rounded-lg bg-white border border-slate-300 text-xs text-slate-900 placeholder:text-slate-400 focus:outline-none focus:border-indigo-500 disabled:bg-slate-100 disabled:text-slate-400"
            />
            <button
              type="submit"
              disabled={inputsDisabled || !typedExcuse.trim()}
              className="p-2 rounded-lg bg-white hover:bg-indigo-600 text-slate-700 hover:text-white border border-slate-300 disabled:opacity-40 transition cursor-pointer"
              aria-label="Send typed defense"
            >
              <Send className="w-3.5 h-3.5" />
            </button>
          </form>

          {/* 1/Week Golden Cheat / Party Pass Button */}
          <button
            type="button"
            disabled={isSubmitting || isRecording || isWindowExpired || (isCravingLocked && passesLeft <= 0)}
            onClick={() =>
              void onSubmitTextDefense('Redeeming my 1/Week Golden Cheat & Party Pass', true)
            }
            className={`w-full py-2 px-3 rounded-xl border text-xs font-bold flex items-center justify-between transition disabled:opacity-50 cursor-pointer ${
              passesLeft > 0
                ? 'border-amber-300 bg-amber-50 hover:bg-amber-100/80 text-amber-900'
                : 'border-rose-300 bg-rose-50 hover:bg-rose-100/70 text-rose-800'
            }`}
          >
            <span className="flex items-center gap-1.5">
              <Ticket className="w-3.5 h-3.5 text-amber-600" />
              Use Weekly Golden Cheat / Party Pass
            </span>
            <span className="font-mono text-[11px]">
              {passesLeft > 0 ? `${passesLeft}/${passLimit} Left` : `0/${passLimit} Left (Mon)`}
            </span>
          </button>
        </div>
      )}
    </div>
  );
}

function VerdictCard({
  defense,
  initialStress,
  stepsToday,
  dailyStepGoal,
  requiredSteps,
  walkSteps,
  unlockSecondsLeft,
  isUnlockExpired,
  onChangeWalkSteps,
}: {
  defense: DefenseResponse;
  initialStress: number;
  stepsToday: number;
  dailyStepGoal: number;
  requiredSteps: number;
  walkSteps: number;
  unlockSecondsLeft: number | null;
  isUnlockExpired: boolean;
  onChangeWalkSteps: (steps: number) => void;
}) {
  const liveUnlockSecs = unlockSecondsLeft ?? defense.unlockSeconds;
  // Card 1: CRAVING_LOCK
  if (defense.verdictCode === 'CRAVING_LOCK') {
    return (
      <div className="p-3 rounded-xl bg-rose-50 border border-rose-200 space-y-2 text-xs">
        <div className="flex items-center justify-between gap-2">
          <div className="font-extrabold text-rose-800 flex items-center gap-1.5">
            {defense.perjuryDetected ? (
              <ShieldAlert className="w-4 h-4 text-rose-600 shrink-0" />
            ) : (
              <Lock className="w-4 h-4 text-rose-600 shrink-0" />
            )}
            <span>{defense.verdictTitle}</span>
          </div>
          <span className="font-mono text-[10px] px-1.5 py-0.5 rounded bg-rose-100 text-rose-800 font-bold shrink-0">
            {defense.cooldownMinutes}m LOCK
          </span>
        </div>

        <p className="text-[11px] text-rose-900/85 leading-relaxed">{defense.verdictSummary}</p>

        {defense.trimmedCart && (
          <div className="flex items-center justify-between px-2.5 py-1.5 rounded-lg bg-white border border-rose-200 text-[11px] font-mono">
            <span className="text-slate-700">
              Cart:{' '}
              <span className="line-through text-slate-400">
                ₹{defense.trimmedCart.originalTotalInr}
              </span>{' '}
              → <strong className="text-indigo-700">₹{defense.trimmedCart.trimmedTotalInr}</strong>
            </span>
            <span className="text-emerald-700 font-bold">
              Saved ₹{defense.trimmedCart.savedInr}
            </span>
          </div>
        )}

        <div className="flex flex-wrap gap-1.5 pt-0.5 text-[10px] font-mono">
          {defense.savedAmountInr > 0 && (
            <span className="px-2 py-0.5 rounded-md bg-emerald-100 text-emerald-800 border border-emerald-200 font-bold">
              +₹{defense.savedAmountInr} Saved Jar
            </span>
          )}
          {defense.replaySkepticismPenaltyPct > 0 && (
            <span className="px-2 py-0.5 rounded-md bg-amber-100 text-amber-900 border border-amber-200">
              Replay #{defense.excuseReplayCountThisWeek} (+{defense.replaySkepticismPenaltyPct}%)
            </span>
          )}
        </div>
      </div>
    );
  }

  // Card 2: WALKOUT_RESET (Fitbit Daily Step Goal completion simulator)
  if (defense.verdictCode === 'WALKOUT_RESET') {
    const safeRequired = Math.max(1, requiredSteps);
    const progress = requiredSteps <= 0 ? 1 : Math.min(1, walkSteps / safeRequired);
    const droppedStress = Math.max(28, Math.round(initialStress - progress * 34));
    const walkDone = requiredSteps <= 0 || walkSteps >= requiredSteps;
    const totalStepsNow = Math.min(dailyStepGoal, stepsToday + walkSteps);
    const stepsLeft = Math.max(0, requiredSteps - walkSteps);

    return (
      <div className="p-3 rounded-xl bg-sky-50 border border-sky-200 space-y-2 text-xs">
        <div className="flex items-center justify-between gap-2">
          <div className="font-extrabold text-sky-900 flex items-center gap-1.5">
            <Footprints className="w-4 h-4 text-sky-600 shrink-0" />
            <span>{defense.verdictTitle}</span>
          </div>
          <span className="font-mono text-[10px] px-1.5 py-0.5 rounded bg-sky-100 text-sky-800 font-bold shrink-0">
            {walkDone ? '21% UNLOCKED' : `${stepsLeft.toLocaleString()} LEFT`}
          </span>
        </div>
        <p className="text-[11px] text-sky-900/85 leading-relaxed">{defense.verdictSummary}</p>

        {/* Interactive Fitbit Daily Goal Walk Simulator */}
        <div className="p-2.5 rounded-lg bg-white border border-sky-200 space-y-1.5">
          <div className="flex justify-between text-[11px] font-mono text-slate-700">
            <span className="font-bold">
              {walkDone
                ? `${dailyStepGoal.toLocaleString()} / ${dailyStepGoal.toLocaleString()} Daily Goal Done!`
                : `${totalStepsNow.toLocaleString()} / ${dailyStepGoal.toLocaleString()} steps`}
            </span>
            <span>
              Stress: {initialStress} → <strong>{droppedStress}</strong>
            </span>
          </div>
          <input
            id="walkout-steps-slider"
            name="walkSteps"
            type="range"
            min={0}
            max={safeRequired}
            step={1}
            value={Math.min(walkSteps, safeRequired)}
            aria-label="Simulate completing Fitbit daily step goal"
            onChange={(e) => onChangeWalkSteps(Number(e.target.value))}
            className="w-full accent-sky-600 cursor-pointer"
          />
          <div className="text-[10px] text-slate-500">
            Drag to complete remaining {requiredSteps.toLocaleString()} steps toward your{' '}
            {dailyStepGoal.toLocaleString()}-step Fitbit daily goal — unlocks checkout below 30%!
          </div>
        </div>
      </div>
    );
  }

  // Card 3: PLEA_DEAL_TRIM
  if (defense.verdictCode === 'PLEA_DEAL_TRIM') {
    return (
      <div className="p-3 rounded-xl bg-amber-50 border border-amber-200 space-y-2 text-xs">
        <div className="flex items-center justify-between gap-2">
          <div className="font-extrabold text-amber-900 flex items-center gap-1.5">
            <Scissors className="w-4 h-4 text-amber-600 shrink-0" />
            <span>{defense.verdictTitle}</span>
          </div>
          <span
            className={`font-mono text-[10px] px-1.5 py-0.5 rounded font-bold shrink-0 ${
              isUnlockExpired
                ? 'bg-rose-100 text-rose-800'
                : 'bg-emerald-100 text-emerald-800'
            }`}
          >
            {isUnlockExpired ? 'EXPIRED' : `UNLOCKED ${liveUnlockSecs}s`}
          </span>
        </div>
        <p className="text-[11px] text-amber-900/85 leading-relaxed">{defense.verdictSummary}</p>
        {defense.trimmedCart && (
          <div className="flex items-center justify-between px-2.5 py-1.5 rounded-lg bg-white border border-amber-200 text-[11px] font-mono">
            <span className="text-slate-700">
              Cart:{' '}
              <span className="line-through text-slate-400">
                ₹{defense.trimmedCart.originalTotalInr}
              </span>{' '}
              → <strong className="text-emerald-700">₹{defense.trimmedCart.trimmedTotalInr}</strong>
            </span>
            <span className="text-emerald-700 font-bold">
              Saved ₹{defense.trimmedCart.savedInr}
            </span>
          </div>
        )}
      </div>
    );
  }

  // Card 4: CHECKOUT_UNLOCKED (Fact-Check Passed OR Weekly Golden Cheat/Party Pass)
  const isPass = defense.verdictSubType === 'CHEAT_PASS_REDEEMED';
  return (
    <div
      className={`p-3 rounded-xl border space-y-2 text-xs ${
        isPass ? 'bg-amber-50 border-amber-300' : 'bg-emerald-50 border-emerald-200'
      }`}
    >
      <div className="flex items-center justify-between gap-2">
        <div
          className={`font-extrabold flex items-center gap-1.5 ${
            isPass ? 'text-amber-900' : 'text-emerald-900'
          }`}
        >
          {isPass ? (
            <Ticket className="w-4 h-4 text-amber-600 shrink-0" />
          ) : (
            <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0" />
          )}
          <span>{defense.verdictTitle}</span>
        </div>
        <span
          className={`font-mono text-[10px] px-1.5 py-0.5 rounded font-bold shrink-0 ${
            isUnlockExpired
              ? 'bg-rose-100 text-rose-800'
              : 'bg-emerald-100 text-emerald-800'
          }`}
        >
          {isUnlockExpired ? 'EXPIRED' : `${liveUnlockSecs}s OPEN`}
        </span>
      </div>
      <p className="text-[11px] text-slate-700 leading-relaxed">{defense.verdictSummary}</p>
    </div>
  );
}
