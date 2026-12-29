export type ExecutionMode = 'LIVE' | 'CACHE' | 'FALLBACK';
export type PersonaId = 'didi' | 'dadaji' | 'coach' | 'maa' | 'gymbro' | 'bestie';
export type PhoneTab = 'Swiggy' | 'Zomato' | 'Zepto' | 'Fitbit';

export interface CartItem {
  name: string;
  quantity: number;
  priceInr: number;
  tag: string;
}

export interface FitbitSnapshot {
  sleepHours: number;
  hrvStressScore: number;
  stepsToday: number;
  dailyStepGoal?: number;
  restingHeartRateBpm: number;
  burnoutBanner: string;
}

export interface CrossAppEvidence {
  sourceApp: string;
  timeAgoLabel: string;
  summary: string;
  amountInr: number;
  items: string[];
}

export interface ScenarioPreset {
  id: string;
  title: string;
  subtitle: string;
  appName: string;
  merchantName: string;
  checkoutTimeLabel: string;
  itemSubtotalInr: number;
  feesAndSurgeInr: number;
  totalInr: number;
  healthierLocalAlternativeInr: number;
  suggestedAlternativeLabel: string;
  cheatPassEligible: boolean;
  items: CartItem[];
  fitbit: FitbitSnapshot;
  crossAppEvidence: CrossAppEvidence[];
  defaultProsecutorOpening: string;
}

export interface SttResult {
  transcript: string;
  languageCode: string;
  languageProbability: number;
  latencyMs: number;
  executionMode: ExecutionMode;
  model: string;
  endpoint: string;
  requestId: string;
}

export interface PrismResult {
  impulseCategory: string;
  categoryConfidence: number;
  categoryProbabilities: Record<string, number>;
  urgeSeverityScore: number;
  urgeSeverityConfidence: number;
  urgeSeverityProbabilities: Record<string, number>;
  urgeSeverityLegend: Record<string, string>;
  emotionalImpulseProbability: number;
  latencyMs: number;
  executionMode: ExecutionMode;
  model: string;
  endpoint: string;
}

export interface ChatResult {
  content: string;
  latencyMs: number;
  executionMode: ExecutionMode;
  model: string;
  endpoint: string;
  requestId: string;
}

export interface TtsResult {
  audioBase64: string;
  mimeType: string;
  languageCode: string;
  speaker: string;
  latencyMs: number;
  executionMode: ExecutionMode;
  model: string;
  endpoint: string;
  cacheKey: string | null;
  requestId: string;
}

export interface GuardrailSummary {
  userId: string;
  weeklyCheatPassesRemaining: number;
  weeklyCheatPassLimit: number;
  totalSavedInr: number;
  walkoutStreakCount: number;
  impulsesBeatenCount: number;
  cheatPassWeekKey: string | null;
  weeklyExcuseCounts: Record<string, number>;
}

export interface InterceptRequest {
  presetId: string;
  appName?: string;
  merchantName?: string;
  checkoutTimeLabel?: string;
  cartTotalInr?: number;
  sleepHours?: number;
  hrvStressScore?: number;
  stepsToday?: number;
  dailyStepGoal?: number;
  customItems?: CartItem[];
  customEvidence?: CrossAppEvidence[];
  languageCode?: string;
  persona?: PersonaId;
}

export interface InterceptResponse {
  caseId: string;
  presetId: string;
  status: string;
  appName: string;
  merchantName: string;
  checkoutTimeLabel: string;
  cartTotalInr: number;
  defenseWindowSeconds: number;
  healthierLocalAlternativeInr: number;
  suggestedAlternativeLabel: string;
  cheatPassEligible: boolean;
  items: CartItem[];
  fitbit: FitbitSnapshot;
  crossAppEvidence: CrossAppEvidence[];
  guardrailState: GuardrailSummary;
  prism: PrismResult;
  prosecutorDialogue: ChatResult;
  prosecutorAudio: TtsResult;
  totalPipelineLatencyMs: number;
  createdAt: string;
}

export interface PerjuryLayerResult {
  layerNumber: number;
  layerCode: string;
  title: string;
  status: string;
  verdictImpact: string;
  detail: string;
  evidenceCited: string[];
}

export interface TrimmedCartSummary {
  keptItems: CartItem[];
  removedItems: CartItem[];
  originalTotalInr: number;
  trimmedTotalInr: number;
  savedInr: number;
}

export interface DefendTextRequest {
  caseId: string;
  defenseText?: string;
  persona?: PersonaId;
  languageCode?: string;
  useCheatPass?: boolean;
}

export interface DefenseResponse {
  caseId: string;
  presetId: string;
  status: string;
  defenseSource: 'VOICE' | 'TEXT' | 'CHEAT_PASS';
  defenseTranscript: string;
  excuseCategory: string;
  excuseReplayCountThisWeek: number;
  replaySkepticismPenaltyPct: number;
  perjuryDetected: boolean;
  perjuryHeadline: string | null;
  perjuryLayers: PerjuryLayerResult[];
  verdictCode: 'CRAVING_LOCK' | 'WALKOUT_RESET' | 'PLEA_DEAL_TRIM' | 'CHECKOUT_UNLOCKED';
  verdictSubType:
    | 'PERJURY_CAUGHT'
    | 'COUPON_FOMO_LOCK'
    | 'STRESS_CAP_EXCEEDED'
    | 'CRAVING_LOCK_ACTIVE'
    | 'TRIM_EXCEEDS_CAP'
    | 'HIGH_IMPULSE_LOCK'
    | 'PASS_DENIED'
    | 'WALKOUT_RESET'
    | 'WALKOUT_COMPLETED'
    | 'PLEA_DEAL_TRIMMED'
    | 'GENUINE_MEAL_UNLOCKED'
    | 'CHEAT_PASS_REDEEMED'
    | 'FAST_TRACK_PAID'
    | string;
  verdictTitle: string;
  verdictSummary: string;
  checkoutUnlocked: boolean;
  unlockSeconds: number;
  cooldownMinutes: number;
  finalImpulsePercent: number;
  savedAmountInr: number;
  potentialWalkoutSavingsInr: number;
  requiredWalkSteps?: number;
  dailyStepGoal?: number;
  trimmedCart: TrimmedCartSummary | null;
  guardrailState: GuardrailSummary;
  stt: SttResult | null;
  prism: PrismResult;
  judgeDialogue: ChatResult;
  judgeAudio: TtsResult;
  totalPipelineLatencyMs: number;
  resolvedAt: string;
}

export interface CourtCaseRecord {
  caseId: string;
  presetId: string;
  appName: string;
  merchantName: string;
  cartTotalInr: number;
  status: string;
  prismCategory: string;
  defenseTranscript: string | null;
  excuseCategory: string | null;
  perjuryDetected: boolean | null;
  verdictCode: string | null;
  verdictSubType: string | null;
  verdictTitle: string | null;
  savedAmountInr: number | null;
  checkoutUnlocked: boolean | null;
  createdAt: string;
  resolvedAt: string | null;
}

export interface WalkOutResponse {
  caseId: string;
  stepsCompleted: number;
  requiredSteps: number;
  dailyStepGoal: number;
  totalStepsAfterWalk: number;
  walkCompleted: boolean;
  checkoutUnlocked: boolean;
  unlockSeconds: number;
  initialStressScore: number;
  droppedStressScore: number;
  updatedImpulsePercent: number;
  savedAmountInr: number;
  walkoutStreakCount: number;
  bonusCheatPassEarned: boolean;
  verdictCode: string;
  verdictSubType: string;
  verdictTitle: string;
  summary: string;
  judgeDialogue: ChatResult | null;
  judgeAudio: TtsResult | null;
  guardrailState: GuardrailSummary;
  completedAt: string;
}

export interface HealthResponse {
  status: string;
  service: string;
  javaVersion: string;
  virtualThreadsActive: boolean;
  sarvamMode: 'LIVE' | 'OFFLINE_FALLBACK';
  sarvamProductsCount: number;
}

export interface CompletePaymentResponse {
  caseId: string;
  status: string;
  verdictSubType: string;
  paidAmountInr: number;
  guardrailState: GuardrailSummary;
  paidAt: string;
}

export interface SupportedLanguage {
  code: string;
  name: string;
  nativeLabel: string;
  recommendedMode: string;
}

export interface TranslationResult {
  sourceText: string;
  translatedText: string;
  sourceLanguageCode: string;
  targetLanguageCode: string;
  mode: string;
  latencyMs: number;
  executionMode: ExecutionMode;
  model: string;
  endpoint: string;
  cacheKey: string | null;
}

export interface LocalizedVerdictResponse {
  caseId: string | null;
  sourceLanguageCode: string;
  targetLanguageCode: string;
  targetLanguageName: string;
  mode: string;
  originalVerdictTitle: string;
  localizedVerdictTitle: string;
  originalJudgeVerdict: string;
  localizedJudgeVerdict: string;
  originalSavingsSummary: string;
  localizedSavingsSummary: string;
  verdictTitleTranslation: TranslationResult;
  judgeVerdictTranslation: TranslationResult;
  savingsSummaryTranslation: TranslationResult;
  guardrailState: GuardrailSummary;
  totalLatencyMs: number;
  localizedAt: string;
}

export interface VisionParseResult {
  jobId: string;
  jobStatus: string;
  status?: string;
  extractedText: string;
  pagesProcessed: number;
  pollAttempts: number;
  latencyMs: number;
  executionMode: ExecutionMode;
  model: string;
  endpoint: string;
}

export interface VisionCartParseResponse {
  detectedAppName: string;
  merchantName: string;
  checkoutTimeLabel: string;
  itemSubtotalInr: number;
  feesAndSurgeInr: number;
  totalInr: number;
  lazinessTaxPercent: number;
  items: CartItem[];
  scenario: ScenarioPreset;
  vision: VisionParseResult;
  autoInterceptResult: InterceptResponse | null;
  parsedAt: string;
}
