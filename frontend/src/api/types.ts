export type RoleCode = 'OWNER' | 'PURCHASER' | 'WAREHOUSE' | 'FINANCE' | 'STORE';

export interface Operator {
  id: string;
  name: string;
  role: RoleCode;
  roleLabel: string;
  jobTitle: string;
  readOnly: boolean;
  description: string;
}

export interface OperatorListResponse {
  items: Operator[];
}

export interface MeResponse {
  operator: Operator;
  role: RoleCode;
  roleLabel: string;
  readOnly: boolean;
  permissions: string[];
  roleSource: string;
}

export interface Supplier {
  name: string;
  yearsOnPlatform: number | null;
  yearsOnPlatformDisplay: string;
  yearsOnPlatformMissing: boolean;
}

export interface Channel {
  keyword: string;
  url: string;
}

export interface Provenance {
  snapshotId: string;
  capturedAt: string;
  rawFile: string;
  rawSha256: string;
  extraction: string;
}

export interface Offer {
  offerId: string;
  platform: string;
  title: string;
  url: string;
  imagePath: string;
  sourceImageUrl: string;
  imageCached: boolean;
  listPrice: string | null;
  currency: string;
  priceBasis: string;
  priceNote: string;
  moqText: string | null;
  moqQuantity: number | null;
  moqUnit: string | null;
  moqLabel: string;
  moqMissing: boolean;
  moqNote: string | null;
  supplier: Supplier;
  serviceTags: string[];
  channel: Channel;
  provenance: Provenance;
  dataSource: string;
  dataSourceLabel: string;
  skuCode: string | null;
  skuName: string | null;
  skuCategory: string | null;
  skuIsMain: boolean;
  bindingPrimary: boolean;
}

export interface SkuListItem {
  skuCode: string;
  name: string;
  category: string;
  categorySource: string;
  isMainSku: boolean;
  primaryOfferId: string;
  offerCount: number;
  dataSource: string;
  dataSourceLabel: string;
  primaryOffer: Offer;
}

export interface SkuPage {
  items: SkuListItem[];
  page: number;
  size: number;
  total: number;
  totalPages: number;
  sort: string;
  appliedFilters: { keyword: string | null; category: string | null; source: string | null };
}

export interface SkuSummary {
  skuCode: string;
  name: string;
  category: string;
  categorySource: string;
  isMainSku: boolean;
  primaryOfferId: string;
  offerCount: number;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SkuDetail {
  sku: SkuSummary;
  offers: Offer[];
  notes: Record<string, string>;
}

export interface Snapshot {
  snapshotId: string;
  platform: string;
  sourceKind: string;
  capturedAt: string;
  offerCount: number;
  caveats: string[];
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourceSummary {
  file: string;
  sha256: string;
  channelKeyword: string;
  channelUrl: string;
  capturedAt: string;
  cardCount: number;
  parsedCount: number;
  duplicateCount: number;
  note: string | null;
  dataSource: string;
}

export interface SummaryCounts {
  offers: number;
  internalSkus: number;
  mainSkuOffers: number;
  missingMoqOffers: number;
  missingYearsOffers: number;
  missingPriceOffers: number;
  cachedImages: number;
  missingImages: number;
  suppliers: number;
}

export interface CategoryFacet {
  value: string;
  count: number;
}

export interface SourceFacet {
  value: string;
  label: string;
  offerCount: number;
  skuCount: number;
}

export interface DataSourceLegendItem {
  key: string;
  label: string;
  description: string;
}

export interface CatalogSummary {
  counts: SummaryCounts;
  snapshot: Snapshot;
  sources: SourceSummary[];
  facets: { categories: CategoryFacet[]; sources: SourceFacet[] };
  dataSourceLegend: DataSourceLegendItem[];
}

export interface OfferDetail {
  offer: Offer;
  snapshot: Snapshot;
}

export interface AuditEvent {
  id: number;
  occurredAt: string;
  operator: { id: string; name: string; role: string; roleLabel: string };
  action: string;
  objectType: string;
  objectId: string;
  summary: string;
  details: Record<string, unknown>;
  source: string;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
  totalPages: number;
}

export interface ApiErrorBody {
  code: string;
  category: string;
  message: string;
  path: string;
  timestamp: string;
  details?: Record<string, unknown>;
}

/* ------------------------------ T2 本地 AI 以图找货 ------------------------------ */

export interface AiModelDescriptor {
  provider: string;
  providerLabel: string;
  available: boolean;
  unavailableCode: string | null;
  unavailableMessage: string | null;
  modelId: string;
  modelRevision: string;
  modelSha256: string | null;
  license: string;
  licenseNote: string;
  dimension: number;
  preprocessVersion: string;
  runtime: string;
  runtimeVersion: string;
  modelDirectory: string | null;
  weightsInRepo: boolean;
}

export interface AiSkippedOffer {
  offerId: string;
  reason: string;
  detail: string;
}

export interface AiIndexInfo {
  fingerprint: string;
  state: 'READY' | 'NOT_BUILT' | 'STALE' | string;
  cacheHit: boolean;
  totalOffers: number;
  indexedOffers: number;
  skippedOffers: AiSkippedOffer[];
  buildMs: number;
  builtAt: string | null;
}

export interface AiQueryImage {
  fileName: string;
  byteSize: number;
  sha256: string;
  width: number;
  height: number;
  format: string;
  phash: string;
  phashAlgorithm: string;
}

export interface AiMemberOfferEvidence {
  offerId: string;
  title: string;
  score: number;
  offerRank: number;
  reliable: boolean;
  reliabilityLabel: string;
  imagePath: string;
  url: string;
  dataSource: string;
  phash: string;
  phashDistance: number;
  nearDuplicate: boolean;
  nearDuplicateThreshold: number;
}

export interface AiSkuEvidence {
  metric: string;
  cosineSimilarity: number;
  rank: number;
  threshold: number;
  bestOfferId: string;
  bestOfferScore: number;
  note: string;
  memberOffers: AiMemberOfferEvidence[];
}

export interface AiSkuCandidate {
  rank: number;
  skuCode: string;
  name: string;
  category: string;
  isMainSku: boolean;
  dataSource: string;
  dataSourceLabel: string;
  score: number;
  reliable: boolean;
  reliabilityLabel: string;
  evidence: AiSkuEvidence;
}

export interface AiOfferEvidence {
  metric: string;
  cosineSimilarity: number;
  rank: number;
  threshold: number;
  phash: string;
  phashAlgorithm: string;
  phashDistance: number;
  nearDuplicate: boolean;
  nearDuplicateThreshold: number;
  matchedSkuCode: string | null;
  bestOfferForSku: boolean;
  dataSource: string;
}

export interface AiOfferCandidate {
  rank: number;
  score: number;
  reliable: boolean;
  reliabilityLabel: string;
  offer: Offer;
  evidence: AiOfferEvidence;
}

export interface AiSearchResult {
  searchId: string;
  status: 'RELIABLE_MATCH' | 'NO_RELIABLE_MATCH' | string;
  statusLabel: string;
  reliableMatch: boolean;
  reliabilityNote: string;
  threshold: number;
  thresholdPolicy: string;
  topK: number;
  dataSource: string;
  dataSourceLabel: string;
  policyNotes: string[];
  query: AiQueryImage;
  model: AiModelDescriptor;
  index: AiIndexInfo;
  latencyMs: number;
  skus: AiSkuCandidate[];
  offers: AiOfferCandidate[];
}

export interface AiStatus {
  available: boolean;
  unavailableCode: string | null;
  unavailableMessage: string | null;
  provider: string;
  model: AiModelDescriptor;
  threshold: number;
  topK: number;
  dataSource: string;
  dataSourceLabel: string;
  policyNotes: string[];
  index: AiIndexInfo;
  memory?: {
    usedHeapBytes: number;
    totalHeapBytes: number;
    maxHeapBytes: number;
    availableProcessors: number;
    javaVersion: string;
    javaVendor: string;
  };
}

export interface SalesDay {
  date: string;
  dayOffset: number;
  quantity: number;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SalesHistory {
  windowDays: number;
  fromDate: string;
  toDate: string;
  completeDaysOnly: boolean;
  timeZone: string;
  total: number;
  averageDailySales: string;
  history: SalesDay[];
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface StoreProduct {
  skuCode: string;
  skuName: string;
  isMainSku: boolean;
  primaryOfferId: string;
  offerTitle: string;
  imagePath: string;
  imageCached: boolean;
  sourceImageUrl: string;
  sourceUrl: string;
  supplierName: string;
  dataSource: string;
  dataSourceLabel: string;
  imageNote: string;
}

export interface WarehouseStock {
  warehouseId: string;
  warehouseName: string;
  sellableQuantity: number;
}

export interface StoreInventory {
  sellableStock: number;
  status: string;
  statusLabel: string;
  outOfStockDays: number;
  warehouses: WarehouseStock[];
  dataSource: string;
  dataSourceLabel: string;
  statusNote: string;
  outOfStockNote: string;
}

export interface StoreEvent {
  eventId: number;
  eventType: string;
  eventLabel: string;
  occurredAt: string;
  sellableQuantity: number;
  source: string;
  dataSource: string;
  dataSourceLabel: string;
  note: string | null;
}

export interface StoreInfo {
  storeId: string;
  name: string;
  description: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface StoreOverview {
  store: StoreInfo;
  asOfDate: string;
  timeZone: string;
  product: StoreProduct;
  inventory: StoreInventory;
  sales: SalesHistory;
  recoveryEvents: StoreEvent[];
  dataSourceLegend: DataSourceLegendItem[];
  notes: Record<string, string>;
}

export interface ReplenishmentInputs {
  salesTotal: number;
  salesWindowDays: number;
  averageDailySales: string;
  averageDailySalesBasis: string;
  leadTimeDays: number;
  coverageDays: number;
  sellableStock: number;
  incomingNotAccepted: number;
  targetInventory: number;
  targetInventoryBasis: string;
}

export interface ReplenishmentSalesWindow {
  windowDays: number;
  fromDate: string;
  toDate: string;
  completeDaysOnly: boolean;
  timeZone: string;
}

export interface ReplenishmentOverride {
  overrideId: number;
  quantity: number;
  originalSuggestion: number;
  reason: string;
  createdAt: string;
  operatorId: string;
  operatorName: string;
  role: string;
  roleLabel: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface ReplenishmentSuggestion {
  skuCode: string;
  skuName: string;
  isMainSku: boolean;
  monitored: boolean;
  needsReplenishment: boolean;
  alertLabel: string;
  suggestion: number;
  effectiveQuantity: number;
  inputs: ReplenishmentInputs;
  formula: string;
  formulaExpanded: string;
  salesWindow: ReplenishmentSalesWindow;
  salesHistory: SalesDay[];
  override: ReplenishmentOverride | null;
  product: StoreProduct;
  asOfDate: string;
  dataSource: string;
  dataSourceLabel: string;
  notes: Record<string, string>;
}

export interface ReplenishmentSuggestionList {
  asOfDate: string;
  timeZone: string;
  monitoredCount: number;
  items: ReplenishmentSuggestion[];
  dataSourceLegend: DataSourceLegendItem[];
  notes: Record<string, string>;
}

export interface ReplenishmentOverrideResult {
  suggestion: ReplenishmentSuggestion;
  overrideId: number;
  auditEventId: number;
  message: string;
}
