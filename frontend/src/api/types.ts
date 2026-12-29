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
  activeForNewPurchase: boolean;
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
  actionLabel: string;
  category: string;
  categoryLabel: string;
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

/* ------------------------------ T3 供应商比较与内部 SKU 建档 ------------------------------ */

export interface SourcingWeights {
  price: number;
  leadTime: number;
  quality: number;
  platformYears: number;
}

export interface SourcingPriceField {
  value: string | null;
  display: string;
  currency: string;
  missing: boolean;
  priceBasis: string;
  priceNote: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingMoqField {
  quantity: number | null;
  display: string;
  missing: boolean;
  rawDisplay: string;
  text: string | null;
  unit: string | null;
  note: string | null;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingPlatformYearsField {
  value: number | null;
  display: string;
  missing: boolean;
  rawDisplay: string;
  note: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingSnapshotFields {
  listPrice: SourcingPriceField;
  moq: SourcingMoqField;
  platformYears: SourcingPlatformYearsField;
}

export interface SourcingCustomizationEvidence {
  evidenced: boolean;
  status: 'EVIDENCED' | 'UNVERIFIED' | string;
  label: string;
  keyword: string;
  evidenceText: string;
  note: string;
  basis: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingMoqAssessment {
  requestedQuantity: number | null;
  status: 'NOT_EVALUATED' | 'SATISFIED' | 'NOT_SATISFIED' | 'MOQ_MISSING' | string;
  label: string;
  satisfied: boolean | null;
  detail: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingInternalMetrics {
  leadTimeDays: number | null;
  leadTimeDisplay: string;
  leadTimeMissing: boolean;
  qualificationRate: string | null;
  qualificationRateDisplay: string;
  qualificationRateMissing: boolean;
  sampleSize: number | null;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface SourcingRecommendationFactor {
  key: string;
  label: string;
  valueDisplay: string;
  available: boolean;
  missing: boolean;
  score: number | null;
  weight: number;
  normalizedWeight: number | null;
  contribution: number | null;
  formula: string | null;
  explanation: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingDataCompleteness {
  availableFields: number;
  totalFields: number;
  ratio: number;
  percent: string;
  label: string;
  missingFields: string[];
  note: string;
}

export interface SourcingHardConstraint {
  key: string;
  label: string;
  valueDisplay: string;
  status: string;
  statusLabel: string;
  satisfied: boolean | null;
  detail: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingRecommendationReason {
  key: string;
  label: string;
  text: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface SourcingSourceData {
  dataSource: string;
  dataSourceLabel: string;
  snapshotId: string;
  capturedAt: string;
  rawFile: string;
  rawSha256: string;
  channelKeyword: string;
  channelUrl: string;
  extraction: string;
  sourceUrl: string;
  sourceImageUrl: string;
}

export interface ComparisonOffer {
  rank: number;
  recommended: boolean;
  recommendationLabel: string;
  offer: Offer;
  snapshotFields: SourcingSnapshotFields;
  customization: SourcingCustomizationEvidence;
  moqAssessment: SourcingMoqAssessment;
  internalMetrics: SourcingInternalMetrics;
  score: number | null;
  scoreDisplay: string;
  dataCompleteness: SourcingDataCompleteness;
  factors: SourcingRecommendationFactor[];
  reasons: SourcingRecommendationReason[];
  hardConstraints: SourcingHardConstraint[];
  sourceData: SourcingSourceData;
  rankingDataSource: string;
  rankingDataSourceLabel: string;
}

export interface SourcingRecommendation {
  offerId: string;
  offerTitle: string;
  score: number | null;
  label: string;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
  autoSelected: boolean;
  summaryReasons: string[];
}

export interface ConfirmedSource {
  confirmationId: number;
  skuCode: string;
  offerId: string;
  offerTitle: string;
  supplierName: string;
  listPrice: string | null;
  moqDisplay: string;
  imagePath: string;
  url: string;
  operatorId: string;
  operatorName: string;
  role: string;
  roleLabel: string;
  confirmedAt: string;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface SupplierComparison {
  skuCode: string;
  skuName: string;
  category: string;
  isMainSku: boolean;
  offerCount: number;
  generatedAt: string;
  weights: SourcingWeights;
  defaultWeights: SourcingWeights;
  weightsSource: string;
  weightsNote: string;
  requestedQuantity: number | null;
  requestedQuantityNote: string;
  offers: ComparisonOffer[];
  recommendation: SourcingRecommendation | null;
  confirmedSource: ConfirmedSource | null;
  notes: Record<string, string>;
  dataSourceLegend: DataSourceLegendItem[];
}

export interface SourceConfirmationResult {
  comparison: SupplierComparison;
  confirmedSource: ConfirmedSource;
  auditEventId: number;
  message: string;
}

export interface OfferBindingResult {
  comparison: SupplierComparison;
  binding: {
    skuCode: string;
    offerId: string;
    primary: boolean;
    offerCount: number;
    offerTitle: string;
    supplierName: string;
  };
  auditEventId: number;
  message: string;
}

export interface SkuCreationResult {
  skuCode: string;
  skuName: string;
  category: string;
  primaryOfferId: string;
  offer: Offer;
  comparison: SupplierComparison;
  auditEventId: number;
  message: string;
}

/* ------------------------------ T5 创建采购单与独立数量链 ------------------------------ */

export interface PurchaseOrderOperator {
  operatorId: string;
  operatorName: string;
  role: string;
  roleLabel: string;
}

export interface PurchaseOrderStage {
  code: string;
  label: string;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface PurchaseOrderQuantityChain {
  orderedQuantity: number;
  platformPaidQuantity: number;
  supplierDeclaredShippedQuantity: number;
  inTransitQuantity: number;
  unshippedQuantity: number;
  warehouseReceivedQuantity: number;
  receivedNotAcceptedQuantity: number;
  acceptedQualifiedQuantity: number;
  pendingListingQuantity: number;
  listedSellableQuantity: number;
  defectiveQuantity: number;
  cancelledUnshippedQuantity: number;
  settledQuantity: number;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface PurchaseOrderAllocation {
  warehouseId: string;
  warehouseName: string;
  quantity: number;
  declaredShippedQuantity: number;
  shippableRemainingQuantity: number;
}

export interface PurchaseOrderMoq {
  quantity: number | null;
  text: string | null;
  unit: string | null;
  label: string;
  missing: boolean;
  note: string;
}

export interface PurchaseOrderSourceSnapshot {
  snapshotId: string;
  capturedAt: string;
  rawFile: string;
  rawSha256: string;
  channelKeyword: string;
  channelUrl: string;
  extraction: string;
  sourceUrl: string;
  sourceImageUrl: string;
  imagePath: string;
  imageCached: boolean;
  platform: string;
  dataSource: string;
  dataSourceLabel: string;
  priceBasis: string;
  priceNote: string;
}

export interface PurchaseOrderOverrideSnapshot {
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

export interface PurchaseOrderReplenishmentContext {
  skuCode: string;
  suggestedQuantity: number;
  effectiveQuantity: number;
  quantitySource: string;
  quantitySourceLabel: string;
  override: PurchaseOrderOverrideSnapshot | null;
  inputs: ReplenishmentInputs;
  formulaExpanded: string;
  asOfDate: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface PurchaseOrderLine {
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  offerId: string;
  offerTitle: string;
  supplierId: string;
  supplierName: string;
  unitPrice: string;
  currency: string;
  orderedQuantity: number;
  lineAmount: string;
  acceptedCost: string;
  moq: PurchaseOrderMoq;
  moqMissingAcknowledged: boolean;
  sourceSnapshot: PurchaseOrderSourceSnapshot;
  creationQuantitySource: string;
  creationQuantitySourceLabel: string;
  replenishment: PurchaseOrderReplenishmentContext | null;
  allocations: PurchaseOrderAllocation[];
  shipmentSummary: PurchaseOrderShipmentSummary;
  shortReservation: PurchaseOrderShortReservation;
  shipmentBatches: PurchaseOrderShipmentBatch[];
  quantityChain: PurchaseOrderQuantityChain;
  notes: Record<string, string>;
}

export interface PurchaseOrderDetail {
  purchaseOrderId: string;
  supplierId: string;
  supplierName: string;
  stage: PurchaseOrderStage;
  currency: string;
  totalAmount: string;
  totalQuantity: number;
  lineCount: number;
  createdAt: string;
  createdBy: PurchaseOrderOperator;
  creationDataSource: string;
  creationDataSourceLabel: string;
  closed: boolean;
  closedAt: string | null;
  platformOrder: PurchaseOrderPlatformOrder | null;
  prepayment: PurchaseOrderPrepayment | null;
  fulfillmentBoundary: PurchaseOrderFulfillmentBoundary;
  shipmentBatches: PurchaseOrderShipmentBatch[];
  shipmentSummary: PurchaseOrderShipmentSummary;
  shortReservation: PurchaseOrderShortReservation;
  receivableRemainingQuantity: number;
  acceptedCost: string;
  acceptedCostNote: string;
  acceptedCostLines: PurchaseOrderAcceptedCostLine[];
  acceptances: WarehouseAcceptance[];
  discrepancyItems: DiscrepancyItem[];
  listings: WarehouseListing[];
  pendingDiscrepancyCount: number;
  supplierPendingRefund: string;
  supplierPendingRefundQuantity: number;
  supplierRefundLines: SupplierRefundLine[];
  supplierPendingRefundNote: string;
  refundArrivedAmount: string;
  refundArrivedQuantity: number;
  supplierRefundOutstandingAmount: string;
  refundStatus: string;
  refundStatusLabel: string;
  refundArrival: PurchaseOrderRefundArrival | null;
  refundArrivals: PurchaseOrderRefundArrival[];
  closeReadiness: PurchaseOrderCloseReadiness;
  closedBy: PurchaseOrderOperator | null;
  lines: PurchaseOrderLine[];
  quantityChain: PurchaseOrderQuantityChain;
  dataSourceLegend: DataSourceLegendItem[];
  notes: Record<string, string>;
}

export interface PurchaseOrderListItem {
  purchaseOrderId: string;
  supplierId: string;
  supplierName: string;
  stage: PurchaseOrderStage;
  currency: string;
  totalAmount: string;
  totalQuantity: number;
  lineCount: number;
  quantityChain: PurchaseOrderQuantityChain;
  platformOrder: PurchaseOrderPlatformOrder | null;
  prepayment: PurchaseOrderPrepayment | null;
  skuCodes: string[];
  createdAt: string;
  createdBy: PurchaseOrderOperator;
  creationDataSource: string;
  creationDataSourceLabel: string;
}

/* ------------------------------ T6 模拟下单、订单拉取与预付款 ------------------------------ */

/** 模拟 1688 平台订单：待拉取时未视为已支付；订单拉取后视为已支付（模拟）。 */
export interface PurchaseOrderPlatformOrder {
  platformOrderId: string;
  platformOrderNo: string;
  purchaseOrderId: string;
  status: string;
  statusLabel: string;
  simulated: boolean;
  simulationLabel: string;
  paid: boolean;
  platformPaidQuantity: number;
  currency: string;
  totalQuantity: number;
  totalAmount: string;
  placedAt: string;
  placedBy: PurchaseOrderOperator;
  pulledAt: string | null;
  pulledBy: PurchaseOrderOperator | null;
  dataSource: string;
  dataSourceLabel: string;
  notes: Record<string, string>;
}

/** 模拟预付款：订单拉取后生成且只生成一笔，金额等于平台订单整单金额。 */
export interface PurchaseOrderPrepayment {
  prepaymentId: string;
  purchaseOrderId: string;
  platformOrderId: string;
  platformOrderNo: string;
  amount: string;
  currency: string;
  paidQuantity: number;
  status: string;
  statusLabel: string;
  simulated: boolean;
  simulationLabel: string;
  dataSource: string;
  dataSourceLabel: string;
  recordedAt: string;
  recordedBy: PurchaseOrderOperator;
  note: string;
}

/** 发货/收货状态边界：只有完成订单拉取（视为已支付）后才允许后续发货（T7 交付）。 */
export interface PurchaseOrderFulfillmentBoundary {
  orderPulled: boolean;
  shipmentAllowed: boolean;
  receiptAllowed: boolean;
  reason: string;
  note: string;
}

export interface PurchaseOrderPlatformActionResult {
  purchaseOrder: PurchaseOrderDetail;
  auditEventId: number;
  idempotent: boolean;
  message: string;
}

/* ------------------------------ T7 模拟供应商分批发货 ------------------------------ */

/** 模拟供应商发货批次：只表示供应商声明发货（模拟）与在途，不代表仓库实收或真实物流。 */
export interface PurchaseOrderShipmentBatch {
  shipmentBatchId: string;
  shipmentBatchNo: string;
  purchaseOrderId: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  warehouseId: string;
  warehouseName: string;
  supplierDeclaredQuantity: number;
  status: string;
  statusLabel: string;
  warehouseReceivedQuantity: number;
  remainingReceivableQuantity: number;
  lineReceivableRemainingQuantity: number;
  receivedNotAcceptedQuantity: number;
  receiptStatus: string;
  receiptStatusLabel: string;
  simulated: boolean;
  simulationLabel: string;
  simulatedCarrier: string;
  simulatedTrackingNo: string;
  logisticsNote: string | null;
  declaredAt: string;
  declaredBy: PurchaseOrderOperator;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface PurchaseOrderShipmentSummary {
  declaredShippedQuantity: number;
  inTransitQuantity: number;
  unshippedRemainingQuantity: number;
  batchCount: number;
  warehouseReceivedQuantity: number;
  receivedNotAcceptedQuantity: number;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

/**
 * T11 修复：未发（SHORT）差异待处理预占口径。
 * pendingShortQuantity 是未发余量中被 PENDING SHORT 预占的数量，尚未取消，不是已取消未发；
 * 可创建未发差异余量/可继续声明发货余量 = max(0, 未发余量 - 待处理 SHORT 预占)，发货还受各仓仓配余量限制。
 */
export interface PurchaseOrderShortReservation {
  pendingShortQuantity: number;
  availableToCreateShortQuantity: number;
  availableToShipQuantity: number;
  note: string;
}

export interface PurchaseOrderShipmentActionResult {
  purchaseOrder: PurchaseOrderDetail;
  shipmentBatch: PurchaseOrderShipmentBatch;
  auditEventId: number;
  message: string;
}

/** T11 差异处理结果：返回最新采购单详情、本次差异事项与审计事件。 */
export interface PurchaseOrderDiscrepancyActionResult {
  purchaseOrder: PurchaseOrderDetail;
  discrepancy: DiscrepancyItem;
  auditEventId: number;
  message: string;
}

/** 供应商待退明细：只来自已处理为退款、不补发的差异；金额由服务端按数量 × 冻结单价计算。 */
export interface SupplierRefundLine {
  discrepancyId: string;
  discrepancyType: string;
  typeLabel: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  quantity: number;
  unitPrice: string;
  currency: string;
  refundAmount: string;
  formula: string;
  processingType: string | null;
  processingTypeLabel: string | null;
  processedAt: string | null;
  processedBy: PurchaseOrderOperator | null;
  sourceAcceptanceId: string | null;
  note: string;
}

/** T12 退款到账事实：财务确认本单当前全部供应商待退的模拟到账记录；重复确认幂等、不新增记录。 */
export interface PurchaseOrderRefundArrival {
  refundArrivalId: string;
  purchaseOrderId: string;
  amount: string;
  currency: string;
  refundQuantity: number;
  status: string;
  statusLabel: string;
  simulated: boolean;
  simulationLabel: string;
  dataSource: string;
  dataSourceLabel: string;
  recordedAt: string;
  recordedBy: PurchaseOrderOperator;
  note: string;
}

/** 采购单关闭条件逐项结果：由服务端按真实事实派生（T12）。 */
export interface PurchaseOrderCloseCondition {
  code: string;
  label: string;
  satisfied: boolean;
  detail: string;
}

/** 关闭派生结果：allSatisfied 为 true 时最后一个动作完成后自动关闭，无需额外“关闭”按钮。 */
export interface PurchaseOrderCloseReadiness {
  closed: boolean;
  allSatisfied: boolean;
  conditions: PurchaseOrderCloseCondition[];
  blockingReasons: string[];
}

/** T12 退款到账结果：最新财务视图、本次到账事实、审计事件与是否幂等。 */
export interface RefundArrivalActionResult {
  finance: FinancePurchaseOrder;
  refundArrival: PurchaseOrderRefundArrival;
  auditEventId: number;
  idempotent: boolean;
  message: string;
}

/** 财务视图：预付款、已验收成本、供应商待退与明细、退款到账与关闭条件（T12）。 */
export interface FinancePurchaseOrder {
  purchaseOrderId: string;
  supplierId: string;
  supplierName: string;
  currency: string;
  totalAmount: string;
  totalQuantity: number;
  stage: PurchaseOrderStage;
  platformOrder: PurchaseOrderPlatformOrder | null;
  prepayment: PurchaseOrderPrepayment | null;
  platformPaidQuantity: number;
  acceptedCost: string;
  acceptedCostNote: string;
  receivedNotAcceptedQuantity: number;
  acceptedQualifiedQuantity: number;
  defectiveQuantity: number;
  pendingListingQuantity: number;
  listedSellableQuantity: number;
  receivableRemainingQuantity: number;
  unshippedRemainingQuantity: number;
  cancelledUnshippedQuantity: number;
  acceptedCostLines: PurchaseOrderAcceptedCostLine[];
  supplierPendingRefund: string;
  supplierPendingRefundQuantity: number;
  supplierRefundLines: SupplierRefundLine[];
  supplierPendingRefundNote: string;
  refundArrivedAmount: string;
  refundArrivedQuantity: number;
  supplierRefundOutstandingAmount: string;
  refundStatus: string;
  refundStatusLabel: string;
  refundArrival: PurchaseOrderRefundArrival | null;
  refundArrivals: PurchaseOrderRefundArrival[];
  canConfirmRefundArrival: boolean;
  refundConfirmationBlockedReasons: string[];
  closeReadiness: PurchaseOrderCloseReadiness;
  closedBy: PurchaseOrderOperator | null;
  closed: boolean;
  closedAt: string | null;
  prepaymentStatus: string;
  prepaymentStatusLabel: string;
  dataSourceLegend: DataSourceLegendItem[];
  notes: Record<string, string>;
}

export interface PurchaseOrderCreationResult {
  purchaseOrder: PurchaseOrderDetail;
  auditEventId: number;
  message: string;
}

export interface PurchaseOrderReplenishmentOption {
  monitored: boolean;
  suggestion: number;
  effectiveQuantity: number;
  needsReplenishment: boolean;
  alertLabel: string;
  override: PurchaseOrderOverrideSnapshot | null;
  inputs: ReplenishmentInputs | null;
  formulaExpanded: string | null;
  asOfDate: string | null;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface PurchaseOrderWarehouseOption {
  warehouseId: string;
  warehouseName: string;
}

export interface PurchaseOrderConfirmedSourceOption {
  skuCode: string;
  skuName: string | null;
  isMainSku: boolean;
  offerId: string;
  offerTitle: string | null;
  supplierId: string | null;
  supplierName: string | null;
  unitPrice: string | null;
  currency: string;
  moq: PurchaseOrderMoq | null;
  sourceUrl: string | null;
  sourceImageUrl: string | null;
  imagePath: string | null;
  imageCached: boolean;
  sourceSnapshot: PurchaseOrderSourceSnapshot | null;
  confirmedAt: string;
  confirmedBy: string;
  activeForNewPurchase: boolean;
  boundToSku: boolean;
  eligible: boolean;
  unavailableReason: string | null;
  replenishment: PurchaseOrderReplenishmentOption;
}

export interface PurchaseOrderCreationOptions {
  generatedAt: string;
  warehouses: PurchaseOrderWarehouseOption[];
  confirmedSources: PurchaseOrderConfirmedSourceOption[];
  dataSourceLegend: DataSourceLegendItem[];
  notes: Record<string, string>;
}

/* ------------------------------ T14 真实快照刷新与只读导入记录 ------------------------------ */

export interface SnapshotImportFieldChange {
  before: unknown;
  after: unknown;
}

export interface SnapshotImportChange {
  offerId: string;
  changeType: 'ADDED' | 'UPDATED' | 'DEACTIVATED' | string;
  title?: string | null;
  supplierName?: string | null;
  listPrice?: string | null;
  changedFields?: Record<string, SnapshotImportFieldChange>;
  summary?: string;
  imageCachedAfter?: boolean;
  [key: string]: unknown;
}

export interface SnapshotImportRecord {
  importId: number;
  snapshotId: string;
  contentSha256: string;
  importedAt: string;
  importedById: string;
  importedByName: string;
  sourceName: string;
  snapshotCapturedAt: string;
  offersInSnapshot: number;
  totalOffersAfter: number;
  addedCount: number;
  updatedCount: number;
  deactivatedCount: number;
  unchangedCount: number;
  changes: SnapshotImportChange[];
  note: string | null;
}

export interface SnapshotImportList {
  items: SnapshotImportRecord[];
  total: number;
  currentSnapshotId: string;
  note: string;
}

/* ------------------------------ T8 仓库实收与收货边界 ------------------------------ */

/** 仓库上下文：当前所选仓库决定仓库作业页与接口可见的批次范围。 */
export interface WarehouseContext {
  warehouseId: string;
  warehouseName: string;
}

export interface WarehouseContextList {
  generatedAt: string;
  items: WarehouseContext[];
  notes: Record<string, string>;
}

/** 仓库实收记录：只表示某批次在本仓的点收数量，状态为已实收未验收。 */
export interface GoodsReceipt {
  receiptId: string;
  receiptNo: string;
  purchaseOrderId: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  shipmentBatchId: string;
  shipmentBatchNo: string;
  warehouseId: string;
  warehouseName: string;
  receivedQuantity: number;
  status: string;
  statusLabel: string;
  receivedAt: string;
  receivedBy: PurchaseOrderOperator;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

/** 当前仓库上下文中的发货批次：声明发货量、本批已实收、批次剩余与采购行可收余量分别展示。 */
export interface WarehouseReceiptBatch {
  shipmentBatchId: string;
  shipmentBatchNo: string;
  purchaseOrderId: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  warehouseId: string;
  warehouseName: string;
  supplierDeclaredQuantity: number;
  warehouseReceivedQuantity: number;
  remainingReceivableQuantity: number;
  orderedQuantity: number;
  lineReceivedQuantity: number;
  lineReceivableRemainingQuantity: number;
  receivedNotAcceptedQuantity: number;
  acceptedQualifiedQuantity: number;
  defectiveQuantity: number;
  acceptedQuantity: number;
  pendingAcceptanceQuantity: number;
  listedSellableQuantity: number;
  pendingListingQuantity: number;
  acceptanceStatus: string;
  acceptanceStatusLabel: string;
  receiptStatus: string;
  receiptStatusLabel: string;
  purchaseOrderClosed: boolean;
  simulated: boolean;
  simulationLabel: string;
  simulatedCarrier: string;
  simulatedTrackingNo: string;
  logisticsNote: string | null;
  declaredAt: string;
  declaredBy: PurchaseOrderOperator;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface WarehouseReceiptWorklist {
  warehouseId: string;
  warehouseName: string;
  generatedAt: string;
  pendingBatchCount: number;
  pendingReceivableQuantity: number;
  receivedNotAcceptedQuantity: number;
  acceptedQualifiedQuantity: number;
  pendingListingQuantity: number;
  listedSellableQuantity: number;
  defectiveQuantity: number;
  acceptedCost: string;
  receiptCount: number;
  acceptanceCount: number;
  listingCount: number;
  pendingDiscrepancyCount: number;
  batches: WarehouseReceiptBatch[];
  receipts: GoodsReceipt[];
  acceptances: WarehouseAcceptance[];
  listings: WarehouseListing[];
  discrepancies: DiscrepancyItem[];
  inventoryBuckets: InventoryBucket[];
  inventoryMovements: InventoryMovement[];
  notes: Record<string, string>;
}

export interface WarehouseReceiptActionResult {
  purchaseOrder: PurchaseOrderDetail;
  shipmentBatch: WarehouseReceiptBatch;
  receipt: GoodsReceipt;
  worklist: WarehouseReceiptWorklist;
  auditEventId: number;
  message: string;
}

/* ------------------------------ T9 验收、残次与已验收成本 ------------------------------ */

/** 已验收成本明细：只按验收合格量 × 采购行冻结单价计算。 */
export interface PurchaseOrderAcceptedCostLine {
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  unitPrice: string;
  acceptedQualifiedQuantity: number;
  acceptedCost: string;
  formula: string;
  note: string;
}

/** 仓库验收记录：一次验收把某批次本次验收数量拆成验收合格量与残次品量。 */
export interface WarehouseAcceptance {
  acceptanceId: string;
  acceptanceNo: string;
  purchaseOrderId: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  shipmentBatchId: string;
  shipmentBatchNo: string;
  warehouseId: string;
  warehouseName: string;
  acceptedQualifiedQuantity: number;
  defectiveQuantity: number;
  acceptedQuantity: number;
  status: string;
  statusLabel: string;
  acceptedAt: string;
  acceptedBy: PurchaseOrderOperator;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

/** 差异事项：未发（SHORT）由采购创建，到货破损（DAMAGED）由验收残次自动生成；只能处理为退款、不补发。 */
export interface DiscrepancyItem {
  discrepancyId: string;
  discrepancyNo: string;
  purchaseOrderId: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  shipmentBatchId: string | null;
  shipmentBatchNo: string | null;
  warehouseId: string | null;
  warehouseName: string | null;
  discrepancyType: string;
  typeLabel: string;
  quantity: number;
  unitPrice: string;
  amount: string;
  currency: string;
  status: string;
  statusLabel: string;
  sourceAcceptanceId: string | null;
  createdAt: string;
  createdBy: PurchaseOrderOperator;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
  processingType: string | null;
  processingTypeLabel: string | null;
  refundAmount: string | null;
  processedAt: string | null;
  processedBy: PurchaseOrderOperator | null;
  processAuditEventId: number | null;
}

/** 仓库 × 内部 SKU 的库存桶余额：验收合格进入待上架，残次进入残次品；可卖只由上架（T10）写入。 */
export interface InventoryBucket {
  skuCode: string;
  skuName: string;
  warehouseId: string;
  warehouseName: string;
  pendingListingQuantity: number;
  sellableQuantity: number;
  defectiveQuantity: number;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

/** 不可变库存流水：验收只追加，不覆盖历史。 */
export interface InventoryMovement {
  movementId: number;
  occurredAt: string;
  skuCode: string;
  warehouseId: string;
  bucketCode: string;
  bucketLabel: string;
  quantityDelta: number;
  reasonCode: string;
  reasonLabel: string;
  relatedObjectType: string | null;
  relatedObjectId: string | null;
  note: string | null;
  operatorId: string | null;
  operatorName: string | null;
  source: string;
  dataSource: string;
  dataSourceLabel: string;
}

export interface WarehouseAcceptanceActionResult {
  purchaseOrder: PurchaseOrderDetail;
  shipmentBatch: WarehouseReceiptBatch;
  acceptance: WarehouseAcceptance;
  createdDiscrepancy: DiscrepancyItem | null;
  worklist: WarehouseReceiptWorklist;
  auditEventId: number;
  message: string;
}

/* ------------------------------ T10 上架可卖与店铺恢复 ------------------------------ */

/** 上架记录：把某仓库某批次已验收合格且未上架的数量在同一仓库转为可卖库存。 */
export interface WarehouseListing {
  listingId: string;
  listingNo: string;
  purchaseOrderId: string;
  lineId: number;
  lineNo: number;
  skuCode: string;
  skuName: string;
  shipmentBatchId: string;
  shipmentBatchNo: string;
  warehouseId: string;
  warehouseName: string;
  listedQuantity: number;
  status: string;
  statusLabel: string;
  listedAt: string;
  listedBy: PurchaseOrderOperator;
  storeRecoveryEventId: number | null;
  dataSource: string;
  dataSourceLabel: string;
  note: string;
}

export interface WarehouseListingActionResult {
  purchaseOrder: PurchaseOrderDetail;
  shipmentBatch: WarehouseReceiptBatch;
  listing: WarehouseListing;
  storeRecoveryEvent: StoreEvent | null;
  worklist: WarehouseReceiptWorklist;
  auditEventId: number;
  message: string;
}

/* ------------------------------ T13 老板总览、下钻与统一时间线 ------------------------------ */

export interface OverviewStoreShortageItem {
  skuCode: string;
  skuName: string;
  status: string;
  statusLabel: string;
  sellableStock: number;
  outOfStockDays: number;
  imagePath: string;
  imageCached: boolean;
  drillPath: string;
  skuPath: string;
}

export interface OverviewStoreStatus {
  status: string;
  statusLabel: string;
  sellableStock: number;
  outOfStockDays: number;
  outOfStockSkuCount: number;
  onSaleSkuCount: number;
  outOfStockItems: OverviewStoreShortageItem[];
  statusNote: string;
  outOfStockNote: string;
  drillPath: string;
}

export interface OverviewInTransitItem {
  purchaseOrderId: string;
  purchaseOrderPath: string;
  supplierName: string;
  stageCode: string;
  stageLabel: string;
  shipmentBatchId: string;
  shipmentBatchNo: string;
  lineNo: number;
  skuCode: string;
  skuName: string;
  warehouseId: string;
  warehouseName: string;
  supplierDeclaredQuantity: number;
  warehouseReceivedQuantity: number;
  inTransitQuantity: number;
  drillPath: string;
}

export interface OverviewInTransit {
  totalQuantity: number;
  orderCount: number;
  batchCount: number;
  items: OverviewInTransitItem[];
  note: string;
}

export interface OverviewPendingDiscrepancyItem {
  discrepancyId: string;
  purchaseOrderId: string;
  purchaseOrderPath: string;
  supplierName: string;
  lineNo: number;
  skuCode: string;
  skuName: string;
  discrepancyType: string;
  typeLabel: string;
  quantity: number;
  unitPrice: string;
  amount: string;
  amountBasis: string;
  status: string;
  statusLabel: string;
  createdAt: string;
  drillPath: string;
}

export interface OverviewPendingDiscrepancies {
  count: number;
  totalQuantity: number;
  totalAmount: string;
  items: OverviewPendingDiscrepancyItem[];
  note: string;
}

export interface OverviewPendingRefundItem {
  purchaseOrderId: string;
  purchaseOrderPath: string;
  supplierId: string;
  supplierName: string;
  outstandingAmount: string;
  outstandingQuantity: number;
  processedRefundAmount: string;
  refundArrivedAmount: string;
  refundArrivedQuantity: number;
  refundStatus: string;
  refundStatusLabel: string;
  stageCode: string;
  stageLabel: string;
  drillPath: string;
  financePath: string;
}

export interface OverviewPendingRefunds {
  orderCount: number;
  outstandingAmount: string;
  outstandingQuantity: number;
  processedRefundAmount: string;
  refundArrivedAmount: string;
  items: OverviewPendingRefundItem[];
  note: string;
}

export interface OverviewStageBucket {
  stageCode: string;
  stageLabel: string;
  orderCount: number;
  totalQuantity: number;
  totalAmount: string;
  purchaseOrderIds: string[];
  drillPath: string;
}

export interface OverviewOrderItem {
  purchaseOrderId: string;
  supplierName: string;
  skuCodes: string[];
  stageCode: string;
  stageLabel: string;
  totalAmount: string;
  totalQuantity: number;
  platformPaidQuantity: number;
  supplierDeclaredShippedQuantity: number;
  inTransitQuantity: number;
  warehouseReceivedQuantity: number;
  acceptedQualifiedQuantity: number;
  listedSellableQuantity: number;
  defectiveQuantity: number;
  cancelledUnshippedQuantity: number;
  settledQuantity: number;
  pendingDiscrepancyCount: number;
  acceptedCost: string;
  supplierPendingRefund: string;
  refundArrivedAmount: string;
  supplierRefundOutstandingAmount: string;
  closed: boolean;
  createdAt: string;
  drillPath: string;
}

export interface OverviewPurchaseOrders {
  totalOrders: number;
  openOrders: number;
  closedOrders: number;
  totalAmount: string;
  totalQuantity: number;
  stages: OverviewStageBucket[];
  orders: OverviewOrderItem[];
  note: string;
}

export interface OverviewTimelineSummary {
  eventCount: number;
  latestOccurredAt: string | null;
  drillPath: string;
  note: string;
}

export interface OwnerOverview {
  generatedAt: string;
  timeZone: string;
  dataSource: string;
  dataSourceLabel: string;
  store: OverviewStoreStatus;
  inTransit: OverviewInTransit;
  pendingDiscrepancies: OverviewPendingDiscrepancies;
  pendingRefunds: OverviewPendingRefunds;
  purchaseOrders: OverviewPurchaseOrders;
  timeline: OverviewTimelineSummary;
  dataSourceLegend: DataSourceLegendItem[];
  notes: Record<string, string>;
}

export interface TimelineOperator {
  id: string;
  name: string;
  role: string;
  roleLabel: string;
}

export interface TimelineQuantity {
  label: string;
  value: string;
  unit: string;
}

export interface TimelineSource {
  label: string;
  value: string;
  url: string | null;
}

export interface TimelineEvent {
  id: number;
  occurredAt: string;
  operator: TimelineOperator;
  action: string;
  actionLabel: string;
  category: string;
  categoryLabel: string;
  objectType: string;
  objectId: string;
  objectLabel: string;
  purchaseOrderId: string | null;
  skuCode: string | null;
  summary: string;
  source: string;
  sourceLabel: string;
  details: Record<string, unknown>;
  quantities: TimelineQuantity[];
  amount: string | null;
  amountLabel: string | null;
  amountBasis: string | null;
  sources: TimelineSource[];
  simulated: boolean;
  simulationLabel: string | null;
  drillPath: string | null;
}

export interface TimelinePage {
  items: TimelineEvent[];
  page: number;
  size: number;
  total: number;
  totalPages: number;
  scope: string;
  purchaseOrderId: string | null;
  appliedFilters: Record<string, string>;
  notes: string[];
}
