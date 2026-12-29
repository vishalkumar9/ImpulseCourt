import { useCallback, useEffect, useState } from 'react';
import {
  AlertTriangle,
  Presentation,
  RefreshCw,
  Sliders,
  Smartphone,
  Ticket,
} from 'lucide-react';
import {
  completePayment,
  completeWalkout,
  defendWithText,
  defendWithVoice,
  fetchGuardrail,
  fetchHealth,
  fetchPresets,
  fetchRecentCases,
  interceptCheckout,
  resetGuardrail,
} from './api';
import { IntroScreen } from './components/IntroScreen';
import { ScenarioBuilderTab } from './components/ScenarioBuilderTab';
import { StepTimelinePanel } from './components/StepTimelinePanel';
import { CourtroomOverlay } from './components/phone/CourtroomOverlay';
import { FitbitMiniApp } from './components/phone/FitbitMiniApp';
import { MockDeliveryApp } from './components/phone/MockDeliveryApp';
import { PhoneFrame } from './components/phone/PhoneFrame';
import type {
  CourtCaseRecord,
  DefenseResponse,
  FitbitSnapshot,
  GuardrailSummary,
  HealthResponse,
  InterceptResponse,
  PersonaId,
  PhoneTab,
  ScenarioPreset,
  TrimmedCartSummary,
} from './types';
import { stopJudgeAudio } from './utils/audio';

type WorkspaceTab = 'simulation' | 'scenarios';

function toPhoneTab(appName: string): PhoneTab {
  const lower = appName.toLowerCase();
  if (lower.includes('zomato')) return 'Zomato';
  if (lower.includes('zepto')) return 'Zepto';
  return 'Swiggy';
}

export default function App() {
  const [showIntro, setShowIntro] = useState(true);
  const [workspaceTab, setWorkspaceTab] = useState<WorkspaceTab>('simulation');

  const [health, setHealth] = useState<HealthResponse | null>(null);
  const [presets, setPresets] = useState<ScenarioPreset[]>([]);
  const [selectedPresetId, setSelectedPresetId] = useState<string>('swiggy-midnight-craving');
  const [customScenario, setCustomScenario] = useState<ScenarioPreset | null>(null);

  const [phoneTab, setPhoneTab] = useState<PhoneTab>('Swiggy');
  const [persona, setPersona] = useState<PersonaId>('didi');
  const [languageCode, setLanguageCode] = useState<string>('hi-IN');

  const [guardrail, setGuardrail] = useState<GuardrailSummary | null>(null);
  const [recentCases, setRecentCases] = useState<CourtCaseRecord[]>([]);
  const [activeIntercept, setActiveIntercept] = useState<InterceptResponse | null>(null);
  const [isOverlayOpen, setIsOverlayOpen] = useState(false);
  const [activeDefense, setActiveDefense] = useState<DefenseResponse | null>(null);
  const [openingPersona, setOpeningPersona] = useState<PersonaId>('didi');
  const [defensePersona, setDefensePersona] = useState<PersonaId | null>(null);
  const [liveFitbitOverride, setLiveFitbitOverride] = useState<FitbitSnapshot | null>(null);
  const [paidOrderAmount, setPaidOrderAmount] = useState<number | null>(null);
  const [unlockExpiresAt, setUnlockExpiresAt] = useState<number | null>(null);
  const [unlockSecondsLeft, setUnlockSecondsLeft] = useState<number | null>(null);
  const [effectiveTrimmedCart, setEffectiveTrimmedCart] = useState<TrimmedCartSummary | null>(null);

  const startUnlockTimer = useCallback((seconds: number) => {
    const duration = seconds > 0 ? seconds : 90;
    setUnlockExpiresAt(Date.now() + duration * 1000);
    setUnlockSecondsLeft(duration);
  }, []);

  useEffect(() => {
    if (unlockExpiresAt === null || paidOrderAmount !== null) return;
    const tick = () => {
      const remaining = Math.max(0, Math.ceil((unlockExpiresAt - Date.now()) / 1000));
      setUnlockSecondsLeft(remaining);
    };
    tick();
    const id = window.setInterval(tick, 500);
    return () => window.clearInterval(id);
  }, [unlockExpiresAt, paidOrderAmount]);

  const [loadingBoot, setLoadingBoot] = useState(true);
  const [isIntercepting, setIsIntercepting] = useState(false);
  const [isDefending, setIsDefending] = useState(false);
  const [isResetting, setIsResetting] = useState(false);
  const [errorBanner, setErrorBanner] = useState<string | null>(null);

  const loadInitialState = useCallback(async () => {
    setLoadingBoot(true);
    setErrorBanner(null);
    try {
      const [healthData, presetList, guardrailData, casesData] = await Promise.all([
        fetchHealth(),
        fetchPresets(),
        fetchGuardrail(),
        fetchRecentCases(),
      ]);
      setHealth(healthData);
      setPresets(presetList);
      setGuardrail(guardrailData);
      setRecentCases(casesData);
      if (presetList.length > 0) {
        setSelectedPresetId(presetList[0].id);
        setPhoneTab(toPhoneTab(presetList[0].appName));
      }
    } catch (err) {
      setErrorBanner(
        err instanceof Error
          ? `${err.message}. Ensure Spring Boot backend is running on http://localhost:8080.`
          : 'Failed to connect to ImpulseCourt backend on :8080.'
      );
    } finally {
      setLoadingBoot(false);
    }
  }, []);

  useEffect(() => {
    void loadInitialState();
  }, [loadInitialState]);

  const basePreset =
    presets.find((p) => p.id === selectedPresetId) ?? presets[0] ?? null;

  const activePreset = customScenario ?? basePreset;
  const isCustomActive = customScenario !== null;

  const refreshDocketAndGuardrail = async () => {
    try {
      const [g, c] = await Promise.all([fetchGuardrail(), fetchRecentCases()]);
      setGuardrail(g);
      setRecentCases(c);
    } catch {
      // Non-fatal background refresh
    }
  };

  const resetTrialSession = () => {
    stopJudgeAudio();
    setActiveIntercept(null);
    setIsOverlayOpen(false);
    setActiveDefense(null);
    setDefensePersona(null);
    setLiveFitbitOverride(null);
    setPaidOrderAmount(null);
    setUnlockExpiresAt(null);
    setUnlockSecondsLeft(null);
    setEffectiveTrimmedCart(null);
    setErrorBanner(null);
  };

  const handleSelectPresetAndSimulate = (preset: ScenarioPreset) => {
    resetTrialSession();
    setCustomScenario(null);
    setSelectedPresetId(preset.id);
    setPhoneTab(toPhoneTab(preset.appName));
    setWorkspaceTab('simulation');
  };

  const handleApplyCustomScenario = (custom: ScenarioPreset) => {
    resetTrialSession();
    setCustomScenario(custom);
    setSelectedPresetId(custom.id);
    setPhoneTab(toPhoneTab(custom.appName));
    setWorkspaceTab('simulation');
  };

  const handlePhoneTabChange = (tab: PhoneTab) => {
    setPhoneTab(tab);
    if (tab === 'Fitbit') return;
    if (activePreset && toPhoneTab(activePreset.appName) === tab) return;
    const match = presets.find((p) => toPhoneTab(p.appName) === tab);
    if (match) {
      resetTrialSession();
      setCustomScenario(null);
      setSelectedPresetId(match.id);
    }
  };

  const handleTriggerIntercept = async (): Promise<InterceptResponse | null> => {
    if (!activePreset) return null;

    setIsIntercepting(true);
    setErrorBanner(null);
    setActiveDefense(null);
    setDefensePersona(null);
    setLiveFitbitOverride(null);
    setPaidOrderAmount(null);
    setUnlockExpiresAt(null);
    setUnlockSecondsLeft(null);
    setEffectiveTrimmedCart(null);

    const requestPersona = persona;
    try {
      const response = await interceptCheckout(
        isCustomActive
          ? {
              presetId: activePreset.id,
              appName: activePreset.appName,
              merchantName: activePreset.merchantName,
              checkoutTimeLabel: activePreset.checkoutTimeLabel,
              cartTotalInr: activePreset.totalInr,
              sleepHours: activePreset.fitbit.sleepHours,
              hrvStressScore: activePreset.fitbit.hrvStressScore,
              stepsToday: activePreset.fitbit.stepsToday,
              customItems: activePreset.items,
              customEvidence: activePreset.crossAppEvidence,
              languageCode,
              persona: requestPersona,
            }
          : {
              presetId: activePreset.id,
              languageCode,
              persona: requestPersona,
            }
      );
      setOpeningPersona(requestPersona);
      setActiveIntercept(response);
      setIsOverlayOpen(true);
      setGuardrail(response.guardrailState);
      void refreshDocketAndGuardrail();
      return response;
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : 'Intercept failed');
      return null;
    } finally {
      setIsIntercepting(false);
    }
  };

  const handleSubmitTextDefense = async (text: string, useCheatPass = false) => {
    let current = activeIntercept;
    if (!current) {
      current = await handleTriggerIntercept();
      if (!current) return;
    }

    setIsDefending(true);
    setErrorBanner(null);
    const requestPersona = persona;
    try {
      const result = await defendWithText({
        caseId: current.caseId,
        defenseText: text,
        persona: requestPersona,
        languageCode,
        useCheatPass,
      });
      setDefensePersona(requestPersona);
      setActiveDefense(result);
      if (result.trimmedCart) {
        const trimmed = result.trimmedCart;
        setEffectiveTrimmedCart(trimmed);
        setActiveIntercept((prev) =>
          prev && prev.caseId === result.caseId
            ? { ...prev, cartTotalInr: trimmed.trimmedTotalInr, items: trimmed.keptItems }
            : prev
        );
      }
      if (result.checkoutUnlocked) {
        startUnlockTimer(result.unlockSeconds || 90);
      } else {
        setUnlockExpiresAt(null);
        setUnlockSecondsLeft(null);
      }
      setGuardrail(result.guardrailState);
      void refreshDocketAndGuardrail();
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : 'Defense evaluation failed');
    } finally {
      setIsDefending(false);
    }
  };

  const handleSubmitVoiceDefense = async (audioBlob: Blob, filename: string) => {
    let current = activeIntercept;
    if (!current) {
      current = await handleTriggerIntercept();
      if (!current) return;
    }

    setIsDefending(true);
    setErrorBanner(null);
    const requestPersona = persona;
    try {
      const result = await defendWithVoice({
        caseId: current.caseId,
        audioBlob,
        filename,
        languageCode,
        persona: requestPersona,
      });
      setDefensePersona(requestPersona);
      setActiveDefense(result);
      if (result.trimmedCart) {
        const trimmed = result.trimmedCart;
        setEffectiveTrimmedCart(trimmed);
        setActiveIntercept((prev) =>
          prev && prev.caseId === result.caseId
            ? { ...prev, cartTotalInr: trimmed.trimmedTotalInr, items: trimmed.keptItems }
            : prev
        );
      }
      if (result.checkoutUnlocked) {
        startUnlockTimer(result.unlockSeconds || 90);
      } else {
        setUnlockExpiresAt(null);
        setUnlockSecondsLeft(null);
      }
      setGuardrail(result.guardrailState);
      void refreshDocketAndGuardrail();
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : 'Voice defense failed');
    } finally {
      setIsDefending(false);
    }
  };

  const handleCompletePayment = async (amountInr: number) => {
    stopJudgeAudio();
    setUnlockExpiresAt(null);
    setUnlockSecondsLeft(null);
    setIsOverlayOpen(false);
    setPaidOrderAmount(amountInr);
    if (activeIntercept) {
      try {
        const paidRes = await completePayment(activeIntercept.caseId, amountInr);
        setGuardrail(paidRes.guardrailState);
        void refreshDocketAndGuardrail();
      } catch {
        // Non-fatal: keep local confirmation visible even if network blips
      }
    }
  };

  const handleCompleteWalkout = async (caseId: string, stepsCompleted: number) => {
    const requestPersona = persona;
    try {
      const res = await completeWalkout(caseId, stepsCompleted, {
        persona: requestPersona,
        languageCode,
      });
      if (res.walkCompleted && res.checkoutUnlocked) {
        startUnlockTimer(res.unlockSeconds || 90);
        setGuardrail(res.guardrailState);
        setDefensePersona(requestPersona);
        setActiveIntercept((prev) => {
          if (!prev || prev.caseId !== caseId) return prev;
          const updatedFitbit: FitbitSnapshot = {
            ...prev.fitbit,
            hrvStressScore: res.droppedStressScore,
            stepsToday: res.totalStepsAfterWalk,
            burnoutBanner: `Fitbit daily goal completed (${res.totalStepsAfterWalk.toLocaleString()} / ${res.dailyStepGoal.toLocaleString()} steps)`,
          };
          setLiveFitbitOverride(updatedFitbit);
          return {
            ...prev,
            fitbit: updatedFitbit,
          };
        });
        setActiveDefense((prev) =>
          prev && prev.caseId === caseId
            ? {
                ...prev,
                status: 'CHECKOUT_UNLOCKED',
                verdictCode: 'CHECKOUT_UNLOCKED',
                checkoutUnlocked: true,
                unlockSeconds: res.unlockSeconds,
                finalImpulsePercent: res.updatedImpulsePercent,
                verdictSubType: 'WALKOUT_COMPLETED',
                verdictTitle: res.verdictTitle,
                verdictSummary: res.summary,
                judgeDialogue: res.judgeDialogue ?? prev.judgeDialogue,
                judgeAudio: res.judgeAudio ?? prev.judgeAudio,
                guardrailState: res.guardrailState,
              }
            : prev
        );
        void refreshDocketAndGuardrail();
      }
    } catch {
      // Fallback: unlock locally even if background persistence call fails
      setActiveDefense((prev) =>
        prev && prev.caseId === caseId
          ? {
              ...prev,
              verdictCode: 'CHECKOUT_UNLOCKED',
              checkoutUnlocked: true,
              unlockSeconds: 90,
              finalImpulsePercent: 21,
            }
          : prev
      );
    }
  };

  const handleResetDemo = async () => {
    setIsResetting(true);
    try {
      const resetState = await resetGuardrail();
      setGuardrail(resetState);
      resetTrialSession();
      void refreshDocketAndGuardrail();
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : 'Failed to reset guardrail state');
    } finally {
      setIsResetting(false);
    }
  };

  // Screen 0: Animated Left & Right Intro Page with Arrow Demo
  if (showIntro) {
    return (
      <IntroScreen
        sarvamMode={health?.sarvamMode ?? 'READY'}
        onStartSimulation={() => {
          setShowIntro(false);
          setWorkspaceTab('simulation');
        }}
        onOpenScenarioBuilder={() => {
          setShowIntro(false);
          setWorkspaceTab('scenarios');
        }}
      />
    );
  }

  const passesLeft = guardrail?.weeklyCheatPassesRemaining ?? 1;
  const passLimit = guardrail?.weeklyCheatPassLimit ?? 1;
  const isUnlockExpired = Boolean(activeDefense?.checkoutUnlocked) && unlockSecondsLeft === 0;
  const isCheckoutUnlockedNow = Boolean(activeDefense?.checkoutUnlocked) && !isUnlockExpired;

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 px-3 py-4 sm:px-6 sm:py-6">
      <div className="max-w-6xl mx-auto space-y-5">
        {/* Clean Light Top Header Bar */}
        <header className="bg-white border border-slate-200 rounded-2xl p-3.5 sm:p-4 flex flex-wrap items-center justify-between gap-3 shadow-2xs">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-xl bg-indigo-600 text-white flex items-center justify-center font-extrabold text-sm shadow-xs shrink-0">
              IC
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 flex-wrap">
                <h1 className="font-extrabold text-base sm:text-lg tracking-tight text-slate-900">
                  ImpulseCourt
                </h1>
                <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-indigo-50 border border-indigo-200 text-indigo-700 font-semibold">
                  {health?.sarvamMode ?? 'CONNECTING'}
                </span>
              </div>
              <p className="text-xs text-slate-500 truncate">
                100-Second AI Checkout Courtroom • Swiggy • Zomato • Zepto × Fitbit
              </p>
            </div>
          </div>

          {/* Saved Jar, Cheat Pass, Persona, Language & Intro Tour Button */}
          <div className="flex flex-wrap items-center gap-2">
            <div className="px-3 py-1.5 rounded-xl bg-slate-50 border border-slate-200 flex items-center gap-2 text-xs">
              <span className="w-2 h-2 rounded-full bg-emerald-500" />
              <span className="text-slate-500">Saved Jar:</span>
              <span className="font-bold font-mono text-sm text-emerald-700">
                ₹{(guardrail?.totalSavedInr ?? 0).toLocaleString()}
              </span>
            </div>

            <div className="px-3 py-1.5 rounded-xl bg-slate-50 border border-slate-200 flex items-center gap-1.5 text-xs">
              <Ticket
                className={`w-3.5 h-3.5 ${passesLeft > 0 ? 'text-amber-600' : 'text-rose-600'}`}
              />
              <span className="text-slate-500">Pass:</span>
              <span
                className={`font-bold font-mono ${
                  passesLeft > 0 ? 'text-amber-700' : 'text-rose-600'
                }`}
              >
                {passesLeft}/{passLimit}
              </span>
              <button
                type="button"
                disabled={isResetting}
                onClick={() => void handleResetDemo()}
                title="Reset Weekly Pass, Replay Counter & Saved Jar"
                className="ml-0.5 p-1 rounded-md hover:bg-slate-200/70 text-slate-500 hover:text-slate-800 transition cursor-pointer"
              >
                <RefreshCw className={`w-3 h-3 ${isResetting ? 'animate-spin' : ''}`} />
              </button>
            </div>

            <select
              id="prosecutor-persona-select"
              name="persona"
              aria-label="Prosecutor Persona"
              value={persona}
              onChange={(e) => setPersona(e.target.value as PersonaId)}
              className="text-xs rounded-xl px-2.5 py-2 bg-slate-50 border border-slate-200 text-slate-800 focus:outline-none focus:border-indigo-500"
            >
              <option value="didi">CA Didi</option>
              <option value="dadaji">Strict Dadaji</option>
              <option value="maa">Indian Mom (Maa)</option>
              <option value="gymbro">Gym &amp; Macro Coach</option>
              <option value="bestie">Sarcastic Bestie</option>
              <option value="coach">Walk-Out Coach</option>
            </select>

            <select
              id="audio-language-select"
              name="languageCode"
              aria-label="Audio Language"
              value={languageCode}
              onChange={(e) => setLanguageCode(e.target.value)}
              className="text-xs rounded-xl px-2.5 py-2 bg-slate-50 border border-slate-200 text-slate-800 focus:outline-none focus:border-indigo-500"
            >
              <option value="hi-IN">Hinglish / Hindi (hi-IN)</option>
              <option value="en-IN">Indian English (en-IN)</option>
              <option value="gu-IN">Gujarati • ગુજરાતી (gu-IN)</option>
              <option value="ta-IN">Tamil • தமிழ் (ta-IN)</option>
              <option value="kn-IN">Kannada • ಕನ್ನಡ (kn-IN)</option>
              <option value="te-IN">Telugu • తెలుగు (te-IN)</option>
              <option value="bn-IN">Bengali • বাংলা (bn-IN)</option>
              <option value="pa-IN">Punjabi • ਪੰਜਾਬੀ (pa-IN)</option>
              <option value="mr-IN">Marathi • मराठी (mr-IN)</option>
              <option value="ml-IN">Malayalam • മലയാളം (ml-IN)</option>
              <option value="od-IN">Odia • ଓଡ଼ିଆ (od-IN)</option>
              <option value="mai-IN">Maithili • मैथिली (mai-IN)</option>
            </select>

            <button
              type="button"
              onClick={() => {
                stopJudgeAudio();
                setShowIntro(true);
              }}
              className="px-2.5 py-2 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 text-slate-600 hover:text-indigo-600 text-xs font-semibold flex items-center gap-1.5 transition cursor-pointer"
            >
              <Presentation className="w-3.5 h-3.5" />
              Intro
            </button>
          </div>
        </header>

        {/* 2 Primary Workspace Tabs: 1. Simulation  |  2. Preset & Custom Scenario */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div
            role="tablist"
            aria-label="ImpulseCourt Workspace Tabs"
            className="inline-flex p-1 rounded-2xl bg-white border border-slate-200 shadow-2xs gap-1"
          >
            <button
              type="button"
              role="tab"
              aria-selected={workspaceTab === 'simulation'}
              onClick={() => setWorkspaceTab('simulation')}
              className={`px-4 py-2 rounded-xl text-xs sm:text-sm font-bold flex items-center gap-2 transition cursor-pointer ${
                workspaceTab === 'simulation'
                  ? 'bg-indigo-600 text-white shadow-xs'
                  : 'text-slate-600 hover:text-slate-900 hover:bg-slate-50'
              }`}
            >
              <Smartphone className="w-4 h-4" />
              1. Live Simulation
            </button>

            <button
              type="button"
              role="tab"
              aria-selected={workspaceTab === 'scenarios'}
              onClick={() => setWorkspaceTab('scenarios')}
              className={`px-4 py-2 rounded-xl text-xs sm:text-sm font-bold flex items-center gap-2 transition cursor-pointer ${
                workspaceTab === 'scenarios'
                  ? 'bg-indigo-600 text-white shadow-xs'
                  : 'text-slate-600 hover:text-slate-900 hover:bg-slate-50'
              }`}
            >
              <Sliders className="w-4 h-4" />
              2. Preset &amp; Custom Scenario
              {isCustomActive && (
                <span
                  className={`text-[10px] px-1.5 py-0.5 rounded-full font-semibold ${
                    workspaceTab === 'scenarios'
                      ? 'bg-white/20 text-white'
                      : 'bg-amber-100 text-amber-800'
                  }`}
                >
                  Custom
                </span>
              )}
            </button>
          </div>

          {activePreset && (
            <div className="text-xs text-slate-500">
              Active Scenario:{' '}
              <strong className="text-slate-800">
                {activePreset.appName} • {activePreset.title} (₹{activePreset.totalInr})
              </strong>
            </div>
          )}
        </div>

        {errorBanner && (
          <div className="p-3 rounded-xl bg-rose-50 border border-rose-200 text-xs text-rose-800 flex items-center justify-between gap-3">
            <div className="flex items-center gap-2">
              <AlertTriangle className="w-4 h-4 text-rose-600 shrink-0" />
              <span>{errorBanner}</span>
            </div>
            <button
              type="button"
              onClick={() => void loadInitialState()}
              className="px-2.5 py-1 rounded-lg bg-white hover:bg-rose-100 border border-rose-200 font-semibold shrink-0 cursor-pointer"
            >
              Retry
            </button>
          </div>
        )}

        {/* Workspace Tab Body */}
        {loadingBoot || !activePreset ? (
          <div className="py-20 text-center text-sm text-slate-500 bg-white rounded-2xl border border-slate-200">
            Loading Virtual Smartphone &amp; ImpulseCourt presets from Java backend...
          </div>
        ) : workspaceTab === 'simulation' ? (
          /* TAB 1: SINGLE PHONE UI + STEP-BY-STEP TIMELINE */
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
            {/* Single Virtual Phone UI */}
            <div className="lg:col-span-5 flex flex-col items-center">
              <PhoneFrame
                clockLabel={activePreset.checkoutTimeLabel}
                fitbit={liveFitbitOverride ?? activePreset.fitbit}
                activeTab={phoneTab}
                onSelectTab={handlePhoneTabChange}
                overlay={
                  activeIntercept && isOverlayOpen && phoneTab !== 'Fitbit' ? (
                    <CourtroomOverlay
                      intercept={activeIntercept}
                      defense={activeDefense}
                      trimmedCart={effectiveTrimmedCart}
                      guardrail={guardrail}
                      persona={persona}
                      openingPersona={openingPersona}
                      defensePersona={defensePersona}
                      languageCode={languageCode}
                      unlockSecondsLeft={unlockSecondsLeft}
                      isUnlockExpired={isUnlockExpired}
                      isSubmitting={isDefending}
                      onClose={() => setIsOverlayOpen(false)}
                      onRestartTrial={() => void handleTriggerIntercept()}
                      onCompletePayment={(amt) => void handleCompletePayment(amt)}
                      onCompleteWalkout={handleCompleteWalkout}
                      onSubmitTextDefense={handleSubmitTextDefense}
                      onSubmitVoiceDefense={handleSubmitVoiceDefense}
                    />
                  ) : null
                }
              >
                {phoneTab === 'Fitbit' ? (
                  <FitbitMiniApp
                    preset={
                      liveFitbitOverride
                        ? { ...activePreset, fitbit: liveFitbitOverride }
                        : activePreset
                    }
                    hasActiveTrial={Boolean(activeIntercept && isOverlayOpen)}
                    onReturnToTrial={() => setPhoneTab(toPhoneTab(activePreset.appName))}
                    onBackToCart={() => setPhoneTab(toPhoneTab(activePreset.appName))}
                  />
                ) : (
                  <MockDeliveryApp
                    preset={activePreset}
                    trimmedCart={effectiveTrimmedCart}
                    checkoutUnlocked={isCheckoutUnlockedNow}
                    unlockSecondsLeft={unlockSecondsLeft}
                    isUnlockExpired={isUnlockExpired}
                    paidOrderAmount={paidOrderAmount}
                    isIntercepting={isIntercepting}
                    onProceedToPay={() => void handleTriggerIntercept()}
                    onCompletePayment={(amt) => void handleCompletePayment(amt)}
                    onResetOrder={resetTrialSession}
                  />
                )}
              </PhoneFrame>
            </div>

            {/* Clean Step-by-Step Timeline */}
            <div className="lg:col-span-7">
              <StepTimelinePanel
                preset={activePreset}
                isCustomScenario={isCustomActive}
                intercept={activeIntercept}
                defense={activeDefense}
                trimmedCart={effectiveTrimmedCart}
                paidOrderAmount={paidOrderAmount}
                guardrail={guardrail}
                recentCases={recentCases}
                isIntercepting={isIntercepting}
                onTriggerIntercept={() => void handleTriggerIntercept()}
                onOpenScenarioTab={() => setWorkspaceTab('scenarios')}
              />
            </div>
          </div>
        ) : (
          /* TAB 2: PRESET SCENARIO PICKER & SET YOUR OWN CUSTOM TEST DATA */
          <ScenarioBuilderTab
            presets={presets}
            selectedPresetId={selectedPresetId}
            isCustomActive={isCustomActive}
            initialCustomBase={activePreset}
            onSelectPresetAndSimulate={handleSelectPresetAndSimulate}
            onApplyCustomScenario={handleApplyCustomScenario}
          />
        )}
      </div>
    </div>
  );
}
