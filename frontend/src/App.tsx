import { Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './components/AppShell';
import AuditPage from './pages/AuditPage';
import AiImageSearchPage from './pages/AiImageSearchPage';
import CatalogPage from './pages/CatalogPage';
import FinancePage from './pages/FinancePage';
import NotFoundPage from './pages/NotFoundPage';
import OfferDetailPage from './pages/OfferDetailPage';
import OverviewPage from './pages/OverviewPage';
import PurchaseOrderCreatePage from './pages/PurchaseOrderCreatePage';
import PurchaseOrderDetailPage from './pages/PurchaseOrderDetailPage';
import PurchaseOrdersPage from './pages/PurchaseOrdersPage';
import ReplenishmentPage from './pages/ReplenishmentPage';
import SkuDetailPage from './pages/SkuDetailPage';
import SourceImportsPage from './pages/SourceImportsPage';
import SourcingPage from './pages/SourcingPage';
import StorePage from './pages/StorePage';
import TimelinePage from './pages/TimelinePage';
import WarehouseReceiptsPage from './pages/WarehouseReceiptsPage';

export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route path="/" element={<Navigate to="/overview" replace />} />
        <Route path="/overview" element={<OverviewPage />} />
        <Route path="/timeline" element={<TimelinePage />} />
        <Route path="/catalog" element={<CatalogPage />} />
        <Route path="/catalog/skus/:skuCode" element={<SkuDetailPage />} />
        <Route path="/catalog/offers/:offerId" element={<OfferDetailPage />} />
        <Route path="/sources" element={<SourceImportsPage />} />
        <Route path="/sourcing" element={<SourcingPage />} />
        <Route path="/ai-search" element={<AiImageSearchPage />} />
        <Route path="/store" element={<StorePage />} />
        <Route path="/replenishment" element={<ReplenishmentPage />} />
        <Route path="/purchase-orders" element={<PurchaseOrdersPage />} />
        <Route path="/purchase-orders/new" element={<PurchaseOrderCreatePage />} />
        <Route path="/purchase-orders/:purchaseOrderId" element={<PurchaseOrderDetailPage />} />
        <Route path="/finance" element={<FinancePage />} />
        <Route path="/warehouse" element={<WarehouseReceiptsPage />} />
        <Route path="/audit" element={<AuditPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
