import { useEffect, useState } from 'react';
import {
  Activity,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  CircleDot,
  Database,
  Gavel,
  History,
  Languages,
  Loader2,
  Mic,
  Play,
  ShieldAlert,
  ShieldCheck,
  ShoppingBag,
  Sliders,
} from 'lucide-react';
import { fetchSupportedLanguages, localizeVerdict } from '../api';
import type {
  CourtCaseRecord,
  DefenseResponse,
  GuardrailSummary,
  InterceptResponse,
  LocalizedVerdictResponse,
  PerjuryLayerResult,
  ScenarioPreset,
  SupportedLanguage,
  TrimmedCartSummary,
} from '../types';

interface StepTimelinePanelProps {
  preset: ScenarioPreset;
  isCustomScenario: boolean;
  intercept: InterceptResponse | null;
  defense: DefenseResponse | null;
  trimmedCart?: TrimmedCartSummary | null;
  paidOrderAmount: number | null;
  guardrail: GuardrailSummary | null;
  recentCases: CourtCaseRecord[];
  isIntercepting: boolean;
  onTriggerIntercept: () => void;
  onOpenScenarioTab: () => void;
}

function layerBadgeClasses(status: string): string {
  switch (status) {
    case 'CONTRADICTION':
    case 'PERJURY_BLOCKED':
    case 'PASS_DENIED':
    case 'LOCKED':
    case 'BLOCKED':
      return 'bg-rose-50 text-rose-700 border-rose-200';
    case 'PENALTY':
    case 'WARNING':
    case 'WALKOUT_RESET':
      return 'bg-amber-50 text-amber-800 border-amber-200';
    case 'PASS_REDEEMED':
    case 'PLEA_ACCEPTED':
    case 'PLEA_ELIGIBLE':
      return 'bg-indigo-50 text-indigo-700 border-indigo-200';
    default:
      return 'bg-emerald-50 text-emerald-700 border-emerald-200';
  }
}

function formatCategoryLabel(raw: string): string {
  return raw
    .replace(/_/g, ' ')
    .replace(/\b\w/g, (c) => c.toUpperCase());
}

export function StepTimelinePanel({
  preset,
  isCustomScenario,
  intercept,
  defense,
  trimmedCart,
  paidOrderAmount,
  guardrail,
  recentCases,
  isIntercepting,
  onTriggerIntercept,
  onOpenScenarioTab,
}: StepTimelinePanelProps) {
  // Determine live reached step (1..4)
  const liveStep = paidOrderAmount !== null || defense ? 4 : intercept ? 3 : 1;

  const [selectedStep, setSelectedStep] = useState<number>(liveStep);
  const [showHistory, setShowHistory] = useState(false);
  const [supportedLanguages, setSupportedLanguages] = useState<SupportedLanguage[]>([]);
  const [targetLang, setTargetLang] = useState<string>('ta-IN');
  const [localizedVerdict, setLocalizedVerdict] = useState<LocalizedVerdictResponse | null>(null);
  const [isLocalizing, setIsLocalizing] = useState(false);
  const [localizeError, setLocalizeError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    void fetchSupportedLanguages()
      .then((langs) => {
        if (active && langs.length > 0) {
          setSupportedLanguages(langs);
        }
      })
      .catch(() => {
        // Non-fatal fallback
      });
    return () => {
      active = false;
    };
  }, []);

  // Reset localization output when a new case or defense runs
  useEffect(() => {
    setLocalizedVerdict(null);
    setLocalizeError(null);
  }, [intercept?.caseId, defense?.resolvedAt, paidOrderAmount]);

  const handleLocalizeVerdict = async (langCode: string) => {
    setTargetLang(langCode);
    setIsLocalizing(true);
    setLocalizeError(null);
    try {
      const res = await localizeVerdict({
        caseId: defense?.caseId ?? intercept?.caseId,
        targetLanguageCode: langCode,
        verdictTitle:
          defense?.verdictTitle ??
          (paidOrderAmount !== null ? `Order Paid (₹${paidOrderAmount})` : undefined),
        judgeDialogue: defense?.judgeDialogue.content ?? intercept?.prosecutorDialogue.content,
        savedAmountInr: defense?.savedAmountInr ?? 0,
      });
      setLocalizedVerdict(res);
    } catch (err) {
      setLocalizeError(err instanceof Error ? err.message : 'Mayura v1 translation failed');
    } finally {
      setIsLocalizing(false);
    }
  };

  // Auto-advance selected step when trial progresses
  useEffect(() => {
    if (paidOrderAmount !== null || defense) {
      setSelectedStep(4);
    } else if (intercept) {
      setSelectedStep(2);
    } else {
      setSelectedStep(1);
    }
  }, [intercept?.caseId, defense?.resolvedAt, paidOrderAmount]);

  const activePrism = defense ? defense.prism : intercept?.prism ?? null;
  const impulsePct = defense
    ? defense.finalImpulsePercent
    : intercept
    ? Math.min(98, Math.max(12, Math.round(intercept.prism.emotionalImpulseProbability * 100)))
    : null;

  const steps = [
    {
      num: 1,
      title: 'Cart & Fitbit Context Ready',
      subtitle: trimmedCart
        ? `${preset.appName} • ₹${trimmedCart.trimmedTotalInr} (trimmed from ₹${preset.totalInr})`
        : `${preset.appName} • ₹${preset.totalInr} (${preset.items.length} item${
            preset.items.length === 1 ? '' : 's'
          })`,
      reached: true,
      done: Boolean(intercept) || paidOrderAmount !== null,
      icon: ShoppingBag,
    },
    {
      num: 2,
      title: 'Checkout Intercept & Sarvam Prism',
      subtitle: intercept
        ? `${impulsePct}% Craving Risk • ${intercept.prism.latencyMs}ms`
        : 'Triggered when you tap Proceed to Pay',
      reached: Boolean(intercept),
      done: Boolean(intercept),
      icon: Activity,
    },
    {
      num: 3,
      title: '100-Second Voice / Text Defense',
      subtitle: defense
        ? `${defense.defenseSource}: "${defense.defenseTranscript}"`
        : intercept
        ? 'Speak via Mic, type Hinglish, tap a quick chip, or redeem Cheat Pass'
        : 'Awaiting checkout intercept',
      reached: Boolean(intercept),
      done: Boolean(defense) || paidOrderAmount !== null,
      icon: Mic,
    },
    {
      num: 4,
      title: '4-Layer Fact-Check & Final Verdict',
      subtitle:
        paidOrderAmount !== null
          ? `Order Completed • Paid ₹${paidOrderAmount}`
          : defense
          ? defense.verdictTitle
          : 'Java 4-Layer Perjury Audit & Ruling',
      reached: Boolean(defense) || paidOrderAmount !== null,
      done: Boolean(defense) || paidOrderAmount !== null,
      icon: Gavel,
    },
  ];

  return (
    <div className="space-y-4">
      {/* Main Interactive Step Timeline Card */}
      <div className="bg-white border border-slate-200 rounded-2xl p-5 shadow-xs space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-2 pb-3 border-b border-slate-100">
          <div>
            <h2 className="font-extrabold text-base text-slate-900">
              Checkout Trial Timeline
            </h2>
            <p className="text-xs text-slate-500">
              Click any step below to inspect signals without crowding the screen
            </p>
          </div>
          <button
            type="button"
            onClick={onOpenScenarioTab}
            className="px-3 py-1.5 rounded-xl border border-slate-200 bg-slate-50 hover:bg-indigo-50 hover:border-indigo-200 text-slate-700 hover:text-indigo-700 text-xs font-semibold flex items-center gap-1.5 transition cursor-pointer"
          >
            <Sliders className="w-3.5 h-3.5" />
            {isCustomScenario ? 'Editing Custom Data' : 'Change Scenario / Custom Data'}
          </button>
        </div>

        {/* Vertical Timeline Steps */}
        <div className="relative space-y-3">
          {steps.map((step, index) => {
            const Icon = step.icon;
            const isOpen = selectedStep === step.num;
            const isCurrentLive = liveStep === step.num;
            const isLast = index === steps.length - 1;

            return (
              <div key={step.num} className="relative pl-9">
                {/* Connecting Vertical Line */}
                {!isLast && (
                  <div
                    className={`absolute left-[13px] top-8 bottom-[-14px] w-0.5 ${
                      step.done ? 'bg-indigo-500' : 'bg-slate-200'
                    }`}
                  />
                )}

                {/* Step Node Circle */}
                <button
                  type="button"
                  onClick={() => setSelectedStep(step.num)}
                  className={`absolute left-0 top-1.5 w-7 h-7 rounded-full border-2 flex items-center justify-center text-xs font-bold transition cursor-pointer ${
                    step.done
                      ? 'bg-indigo-600 border-indigo-600 text-white'
                      : isCurrentLive
                      ? 'bg-indigo-50 border-indigo-600 text-indigo-700'
                      : 'bg-white border-slate-300 text-slate-400'
                  }`}
                >
                  {step.done ? <CheckCircle2 className="w-4 h-4" /> : step.num}
                </button>

                {/* Step Card Header + Expandable Detail */}
                <div
                  className={`rounded-2xl border transition ${
                    isOpen
                      ? 'border-indigo-200 bg-slate-50/70 shadow-2xs'
                      : 'border-slate-200/80 bg-white hover:border-slate-300'
                  }`}
                >
                  <button
                    type="button"
                    onClick={() => setSelectedStep(step.num)}
                    className="w-full px-4 py-3 flex items-center justify-between gap-3 text-left cursor-pointer"
                  >
                    <div className="min-w-0">
                      <div className="flex items-center gap-2 flex-wrap">
                        <span className="text-xs font-extrabold text-slate-900 flex items-center gap-1.5">
                          <Icon className="w-3.5 h-3.5 text-indigo-600" />
                          Step {step.num}: {step.title}
                        </span>
                        {isCurrentLive && (
                          <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-indigo-100 text-indigo-700">
                            Active
                          </span>
                        )}
                        {step.num === 1 && isCustomScenario && (
                          <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-amber-100 text-amber-800">
                            Custom Data
                          </span>
                        )}
                      </div>
                      <p className="text-xs text-slate-500 truncate mt-0.5">{step.subtitle}</p>
                    </div>
                    <span className="text-slate-400 shrink-0">
                      {isOpen ? (
                        <ChevronUp className="w-4 h-4" />
                      ) : (
                        <ChevronDown className="w-4 h-4" />
                      )}
                    </span>
                  </button>

                  {/* Expanded Step Body */}
                  {isOpen && (
                    <div className="px-4 pb-4 pt-1 border-t border-slate-200/70 space-y-3 text-xs">
                      {step.num === 1 && (
                        <div className="space-y-3 pt-1">
                          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
                            <MetricMiniCard
                              label="Cart Total"
                              value={`₹${trimmedCart ? trimmedCart.trimmedTotalInr : preset.totalInr}`}
                              sub={
                                trimmedCart
                                  ? `Trimmed from ₹${preset.totalInr}`
                                  : `Fees: ₹${preset.feesAndSurgeInr}`
                              }
                            />
                            <MetricMiniCard
                              label="Fitbit Sleep"
                              value={`${preset.fitbit.sleepHours.toFixed(1)} hrs`}
                              sub={preset.fitbit.sleepHours < 6 ? 'Sleep Debt' : 'Rested'}
                            />
                            <MetricMiniCard
                              label="HRV Stress"
                              value={`${preset.fitbit.hrvStressScore}/100`}
                              sub={preset.fitbit.hrvStressScore >= 70 ? 'Elevated' : 'Calm'}
                            />
                            <MetricMiniCard
                              label="48h Receipts"
                              value={`${preset.crossAppEvidence.length}`}
                              sub={
                                preset.crossAppEvidence.length === 0
                                  ? 'Clean Slate'
                                  : preset.crossAppEvidence.map((e) => e.sourceApp).join(', ')
                              }
                            />
                          </div>

                          {!intercept && paidOrderAmount === null && (
                            <div className="flex flex-wrap items-center justify-between gap-2 p-3 rounded-xl bg-indigo-50/70 border border-indigo-200/80">
                              <span className="text-slate-700">
                                Tap <strong>Proceed to Pay</strong> inside the phone (or click here)
                                to start Step 2:
                              </span>
                              <button
                                type="button"
                                disabled={isIntercepting}
                                onClick={onTriggerIntercept}
                                className="px-3.5 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white font-bold flex items-center gap-1.5 transition cursor-pointer disabled:opacity-60"
                              >
                                <Play className="w-3.5 h-3.5 fill-current" />
                                {isIntercepting ? 'Intercepting...' : 'Start Trial'}
                              </button>
                            </div>
                          )}
                        </div>
                      )}

                      {step.num === 2 && (
                        <div className="space-y-3 pt-1">
                          {!intercept ? (
                            <p className="text-slate-500">
                              No checkout intercepted yet. Tap <strong>Proceed to Pay</strong> in
                              the Virtual Phone to run Sarvam Prism &amp; Prosecutor opening.
                            </p>
                          ) : (
                            <>
                              {/* Calibrated Sarvam Prism Probabilities */}
                              <div className="p-3 rounded-xl bg-white border border-slate-200 space-y-2">
                                <div className="flex items-center justify-between">
                                  <span className="font-bold text-slate-800">
                                    Sarvam Prism Decision Probabilities
                                  </span>
                                  <span className="font-mono text-[11px] text-slate-500">
                                    Urge {intercept.prism.urgeSeverityScore.toFixed(1)}/4 •{' '}
                                    {intercept.prism.latencyMs}ms ({intercept.prism.executionMode})
                                  </span>
                                </div>
                                <div className="space-y-1.5">
                                  {Object.entries(intercept.prism.categoryProbabilities).map(
                                    ([cat, prob]) => {
                                      const pct = Math.round(prob * 100);
                                      return (
                                        <div key={cat} className="space-y-0.5">
                                          <div className="flex justify-between text-[11px]">
                                            <span className="text-slate-700">
                                              {formatCategoryLabel(cat)}
                                            </span>
                                            <span className="font-mono font-semibold text-slate-800">
                                              {pct}%
                                            </span>
                                          </div>
                                          <div className="w-full h-1.5 rounded-full bg-slate-100 overflow-hidden">
                                            <div
                                              className="h-full bg-indigo-500 rounded-full"
                                              style={{ width: `${pct}%` }}
                                            />
                                          </div>
                                        </div>
                                      );
                                    }
                                  )}
                                </div>
                              </div>

                              <div className="p-3 rounded-xl bg-white border border-slate-200 space-y-1">
                                <div className="text-[11px] font-bold text-indigo-700">
                                  Prosecutor Indictment (Sarvam 105B •{' '}
                                  {intercept.prosecutorDialogue.latencyMs}ms)
                                </div>
                                <p className="text-slate-700 leading-relaxed">
                                  &ldquo;{intercept.prosecutorDialogue.content}&rdquo;
                                </p>
                              </div>
                            </>
                          )}
                        </div>
                      )}

                      {step.num === 3 && (
                        <div className="space-y-2.5 pt-1">
                          {!intercept ? (
                            <p className="text-slate-500">
                              Intercept a cart first, then defend your order in 100 seconds.
                            </p>
                          ) : !defense ? (
                            <div className="p-3 rounded-xl bg-amber-50 border border-amber-200 text-amber-900 space-y-1">
                              <div className="font-bold flex items-center gap-1.5">
                                <CircleDot className="w-3.5 h-3.5 text-amber-600" />
                                Waiting for Your Input Inside the Phone
                              </div>
                              <p className="text-[11px] text-amber-800 leading-relaxed">
                                Use the <strong>Argue via Mic</strong> button, type a Hinglish
                                reason, tap a quick defense chip, or click{' '}
                                <strong>Proceed &amp; Pay</strong> directly if the Craving Meter is
                                already <strong>&lt; 30%</strong>!
                              </p>
                            </div>
                          ) : (
                            <div className="p-3 rounded-xl bg-white border border-slate-200 space-y-2">
                              <div className="flex flex-wrap items-center justify-between gap-2">
                                <span className="font-bold text-slate-800">
                                  Submitted via {defense.defenseSource}
                                </span>
                                <span className="font-mono text-[11px] px-2 py-0.5 rounded bg-slate-100 text-slate-700">
                                  Category: {defense.excuseCategory} • Replay #
                                  {defense.excuseReplayCountThisWeek}
                                </span>
                              </div>
                              <p className="text-slate-700 italic">
                                &ldquo;{defense.defenseTranscript}&rdquo;
                              </p>
                              <button
                                type="button"
                                onClick={() => setSelectedStep(4)}
                                className="text-[11px] font-bold text-indigo-600 hover:text-indigo-800 cursor-pointer"
                              >
                                View Step 4 Fact-Check &amp; Verdict →
                              </button>
                            </div>
                          )}
                        </div>
                      )}

                      {step.num === 4 && (
                        <div className="space-y-3 pt-1">
                          {paidOrderAmount !== null && (
                            <div className="p-3 rounded-xl bg-emerald-50 border border-emerald-200 flex items-center justify-between text-emerald-900">
                              <span className="font-bold flex items-center gap-1.5">
                                <CheckCircle2 className="w-4 h-4 text-emerald-600" />
                                Payment Completed on Virtual Phone
                              </span>
                              <span className="font-mono font-extrabold text-emerald-700">
                                Paid ₹{paidOrderAmount}
                              </span>
                            </div>
                          )}

                          {defense ? (
                            <>
                              {trimmedCart && (
                                <div className="p-2.5 rounded-xl bg-amber-50 border border-amber-200 flex items-center justify-between text-xs font-mono">
                                  <span className="text-amber-900">
                                    Trimmed Cart:{' '}
                                    <span className="line-through text-slate-500">
                                      ₹{preset.totalInr}
                                    </span>{' '}
                                    →{' '}
                                    <strong className="text-emerald-700">
                                      ₹{trimmedCart.trimmedTotalInr}
                                    </strong>
                                  </span>
                                  <span className="text-emerald-700 font-bold">
                                    Saved ₹
                                    {Math.max(
                                      trimmedCart.savedInr,
                                      preset.totalInr - trimmedCart.trimmedTotalInr
                                    )}
                                  </span>
                                </div>
                              )}
                              <div className="flex items-center justify-between">
                                <span className="font-bold text-slate-800 flex items-center gap-1.5">
                                  {defense.perjuryDetected ? (
                                    <ShieldAlert className="w-4 h-4 text-rose-600" />
                                  ) : (
                                    <ShieldCheck className="w-4 h-4 text-emerald-600" />
                                  )}
                                  4-Layer Perjury Audit Results
                                </span>
                                <span className="font-mono text-[11px] text-slate-500">
                                  Total Pipeline: {defense.totalPipelineLatencyMs}ms
                                </span>
                              </div>

                              <div className="space-y-2">
                                {defense.perjuryLayers.map((layer) => (
                                  <PerjuryLayerRow key={layer.layerCode} layer={layer} />
                                ))}
                              </div>

                              {/* 4-Product Sarvam Latency Strip */}
                              <div className="pt-2 border-t border-slate-200 grid grid-cols-2 sm:grid-cols-4 gap-2 text-[11px] font-mono">
                                <PipelineChip
                                  name="Saaras v4"
                                  latency={defense.stt ? `${defense.stt.latencyMs}ms` : 'TEXT'}
                                  mode={defense.stt?.executionMode ?? 'TEXT'}
                                />
                                <PipelineChip
                                  name="Sarvam Prism"
                                  latency={`${activePrism?.latencyMs ?? 0}ms`}
                                  mode={activePrism?.executionMode ?? 'FALLBACK'}
                                />
                                <PipelineChip
                                  name="Sarvam 105B"
                                  latency={`${defense.judgeDialogue.latencyMs}ms`}
                                  mode={defense.judgeDialogue.executionMode}
                                />
                                <PipelineChip
                                  name="Bulbul v4"
                                  latency={`${defense.judgeAudio.latencyMs}ms`}
                                  mode={defense.judgeAudio.executionMode}
                                />
                              </div>
                            </>
                          ) : (
                            <p className="text-slate-500">
                              {paidOrderAmount !== null
                                ? 'Order completed directly via Low-Craving (<30%) fast-track!'
                                : 'Submit a defense in Step 3 to see the 4-Layer Perjury Fact-Check and final Judge ruling.'}
                            </p>
                          )}

                          {/* Mayura v1 Vernacular Verdict & Saved Jar Localization Panel */}
                          {(defense || paidOrderAmount !== null) && (
                            <div className="p-3 rounded-xl bg-indigo-50/50 border border-indigo-200/80 space-y-2.5">
                              <div className="flex flex-wrap items-center justify-between gap-2">
                                <span className="font-bold text-indigo-900 flex items-center gap-1.5">
                                  <Languages className="w-3.5 h-3.5 text-indigo-600" />
                                  Mayura v1 — Translate Verdict &amp; Saved Jar
                                </span>
                                {localizedVerdict && (
                                  <span className="font-mono text-[10px] px-2 py-0.5 rounded bg-white border border-indigo-200 text-indigo-700">
                                    mayura:v1 • {localizedVerdict.verdictTitleTranslation.executionMode} (
                                    {localizedVerdict.totalLatencyMs}ms)
                                  </span>
                                )}
                              </div>

                              <div className="flex flex-wrap items-center gap-1.5">
                                {(supportedLanguages.length > 0
                                  ? supportedLanguages.slice(0, 6)
                                  : [
                                      { code: 'ta-IN', name: 'Tamil', nativeLabel: 'தமிழ்', recommendedMode: 'modern-colloquial' },
                                      { code: 'mr-IN', name: 'Marathi', nativeLabel: 'मराठी', recommendedMode: 'modern-colloquial' },
                                      { code: 'hi-IN', name: 'Hindi / Hinglish', nativeLabel: 'हिन्दी', recommendedMode: 'code-mixed' },
                                      { code: 'kn-IN', name: 'Kannada', nativeLabel: 'ಕನ್ನಡ', recommendedMode: 'modern-colloquial' },
                                      { code: 'bn-IN', name: 'Bengali', nativeLabel: 'বাংলা', recommendedMode: 'modern-colloquial' },
                                      { code: 'te-IN', name: 'Telugu', nativeLabel: 'తెలుగు', recommendedMode: 'modern-colloquial' },
                                    ]
                                ).map((lang) => (
                                  <button
                                    key={lang.code}
                                    type="button"
                                    disabled={isLocalizing}
                                    onClick={() => void handleLocalizeVerdict(lang.code)}
                                    className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition cursor-pointer disabled:opacity-50 ${
                                      localizedVerdict?.targetLanguageCode === lang.code
                                        ? 'bg-indigo-600 text-white border-indigo-600'
                                        : 'bg-white hover:bg-indigo-50 text-slate-700 border-slate-200 hover:border-indigo-300'
                                    }`}
                                  >
                                    {lang.nativeLabel} ({lang.code.split('-')[0]})
                                  </button>
                                ))}
                                {supportedLanguages.length > 6 && (
                                  <select
                                    id="mayura-language-select"
                                    name="mayuraTargetLanguage"
                                    aria-label="More Mayura v1 languages"
                                    value={targetLang}
                                    disabled={isLocalizing}
                                    onChange={(e) => void handleLocalizeVerdict(e.target.value)}
                                    className="px-2 py-1 rounded-lg bg-white border border-slate-200 text-[11px] text-slate-700 focus:outline-none focus:border-indigo-500"
                                  >
                                    {supportedLanguages.map((lang) => (
                                      <option key={lang.code} value={lang.code}>
                                        {lang.name} ({lang.code})
                                      </option>
                                    ))}
                                  </select>
                                )}
                              </div>

                              {isLocalizing && (
                                <div className="flex items-center gap-1.5 text-[11px] text-indigo-700">
                                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                                  Translating verdict &amp; Saved Jar via Sarvam Mayura v1...
                                </div>
                              )}

                              {localizeError && (
                                <div className="text-[11px] text-rose-700">{localizeError}</div>
                              )}

                              {localizedVerdict && !isLocalizing && (
                                <div className="p-2.5 rounded-xl bg-white border border-indigo-200 space-y-1.5 text-[11px]">
                                  <div className="font-bold text-indigo-900">
                                    {localizedVerdict.localizedVerdictTitle}
                                  </div>
                                  <p className="text-slate-700 leading-relaxed">
                                    {localizedVerdict.localizedJudgeVerdict}
                                  </p>
                                  <div className="pt-1 border-t border-slate-100 text-emerald-700 font-semibold">
                                    {localizedVerdict.localizedSavingsSummary}
                                  </div>
                                </div>
                              )}
                            </div>
                          )}
                        </div>
                      )}
                    </div>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {/* Uncluttered Collapsible H2 Docket & 7-Day Excuse History Drawer */}
      <div className="bg-white border border-slate-200 rounded-2xl shadow-2xs overflow-hidden">
        <button
          type="button"
          onClick={() => setShowHistory((v) => !v)}
          className="w-full px-5 py-3.5 flex items-center justify-between text-xs font-bold text-slate-700 hover:bg-slate-50 transition cursor-pointer"
        >
          <span className="flex items-center gap-2">
            <Database className="w-4 h-4 text-indigo-600" />
            H2 Persisted Case History ({recentCases.length}) &amp; 7-Day Excuse Replays
          </span>
          <span className="flex items-center gap-1 text-slate-500 font-medium">
            {showHistory ? 'Hide' : 'Show'}
            {showHistory ? (
              <ChevronUp className="w-4 h-4" />
            ) : (
              <ChevronDown className="w-4 h-4" />
            )}
          </span>
        </button>

        {showHistory && (
          <div className="px-5 pb-4 pt-2 border-t border-slate-100 space-y-3">
            {guardrail && Object.keys(guardrail.weeklyExcuseCounts).length > 0 && (
              <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
                <span className="text-slate-500 flex items-center gap-1 mr-1">
                  <History className="w-3.5 h-3.5" />
                  7d Excuse Log:
                </span>
                {Object.entries(guardrail.weeklyExcuseCounts).map(([type, count]) => (
                  <span
                    key={type}
                    className={`px-2 py-0.5 rounded-md font-mono border ${
                      count >= 2
                        ? 'bg-amber-50 text-amber-800 border-amber-200'
                        : 'bg-slate-50 text-slate-700 border-slate-200'
                    }`}
                  >
                    {type}: {count}x
                  </span>
                ))}
              </div>
            )}

            {recentCases.length === 0 ? (
              <p className="text-xs text-slate-500">
                No cases recorded yet. Tap Proceed to Pay in the Virtual Phone to log your first H2
                case.
              </p>
            ) : (
              <div className="overflow-x-auto max-h-56 overflow-y-auto">
                <table className="w-full text-xs text-left border-collapse">
                  <thead className="sticky top-0 bg-white">
                    <tr className="border-b border-slate-200 text-slate-500 text-[11px]">
                      <th className="py-1.5 pr-3">Case</th>
                      <th className="py-1.5 pr-3">App / Cart</th>
                      <th className="py-1.5 pr-3">Verdict</th>
                      <th className="py-1.5 text-right">Saved</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {recentCases.map((c) => (
                      <tr key={c.caseId} className="hover:bg-slate-50">
                        <td className="py-2 pr-3 font-mono text-[11px] text-slate-600">
                          {c.caseId}
                        </td>
                        <td className="py-2 pr-3">
                          <span className="font-semibold text-slate-800">{c.appName}</span>{' '}
                          <span className="font-mono text-slate-500">₹{c.cartTotalInr}</span>
                        </td>
                        <td className="py-2 pr-3">
                          <span
                            className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[10px] font-mono font-semibold border ${
                              c.perjuryDetected
                                ? 'bg-rose-50 text-rose-700 border-rose-200'
                                : c.checkoutUnlocked
                                ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                                : 'bg-slate-100 text-slate-700 border-slate-200'
                            }`}
                          >
                            {c.verdictSubType ?? c.status}
                          </span>
                        </td>
                        <td className="py-2 text-right font-mono font-semibold text-emerald-600">
                          {c.savedAmountInr && c.savedAmountInr > 0
                            ? `+₹${c.savedAmountInr}`
                            : '—'}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}

function MetricMiniCard({
  label,
  value,
  sub,
}: {
  label: string;
  value: string;
  sub: string;
}) {
  return (
    <div className="p-2.5 rounded-xl bg-white border border-slate-200">
      <div className="text-[10px] text-slate-500">{label}</div>
      <div className="font-mono font-bold text-sm text-slate-900 mt-0.5">{value}</div>
      <div className="text-[10px] text-slate-500 truncate">{sub}</div>
    </div>
  );
}

function PerjuryLayerRow({ layer }: { layer: PerjuryLayerResult }) {
  return (
    <div className="p-2.5 rounded-xl bg-white border border-slate-200 space-y-1">
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
        <div className="font-bold text-slate-800 flex items-center gap-2">
          <span className="w-5 h-5 rounded-md bg-slate-100 border border-slate-200 font-mono text-[10px] flex items-center justify-center text-slate-600">
            L{layer.layerNumber}
          </span>
          <span>{layer.title}</span>
        </div>
        <span
          className={`text-[10px] font-mono font-bold px-2 py-0.5 rounded-md border ${layerBadgeClasses(
            layer.status
          )}`}
        >
          {layer.status} • {layer.verdictImpact}
        </span>
      </div>
      <p className="text-[11px] text-slate-600 leading-relaxed pl-7">{layer.detail}</p>
      {layer.evidenceCited.length > 0 && (
        <div className="flex flex-wrap gap-1 pl-7">
          {layer.evidenceCited.map((ev, idx) => (
            <span
              key={idx}
              className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-slate-50 text-slate-600 border border-slate-200"
            >
              {ev}
            </span>
          ))}
        </div>
      )}
    </div>
  );
}

function PipelineChip({
  name,
  latency,
  mode,
}: {
  name: string;
  latency: string;
  mode: string;
}) {
  return (
    <div className="p-2 rounded-lg bg-white border border-slate-200">
      <div className="text-slate-500 text-[10px] truncate">{name}</div>
      <div className="flex items-center justify-between mt-0.5">
        <span className="font-bold text-slate-800">{latency}</span>
        <span
          className={`text-[9px] px-1.5 py-0.5 rounded font-semibold ${
            mode === 'LIVE'
              ? 'bg-emerald-50 text-emerald-700'
              : mode === 'CACHE'
              ? 'bg-indigo-50 text-indigo-700'
              : 'bg-slate-100 text-slate-600'
          }`}
        >
          {mode}
        </span>
      </div>
    </div>
  );
}
