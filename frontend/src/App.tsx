import { Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './components/AppShell';
import AuditPage from './pages/AuditPage';
import AiImageSearchPage from './pages/AiImageSearchPage';
import CatalogPage from './pages/CatalogPage';
import NotFoundPage from './pages/NotFoundPage';
import OfferDetailPage from './pages/OfferDetailPage';
import ReplenishmentPage from './pages/ReplenishmentPage';
import SkuDetailPage from './pages/SkuDetailPage';
import SourcingPage from './pages/SourcingPage';
import StorePage from './pages/StorePage';

export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route path="/" element={<Navigate to="/catalog" replace />} />
        <Route path="/catalog" element={<CatalogPage />} />
        <Route path="/catalog/skus/:skuCode" element={<SkuDetailPage />} />
        <Route path="/catalog/offers/:offerId" element={<OfferDetailPage />} />
        <Route path="/sourcing" element={<SourcingPage />} />
        <Route path="/ai-search" element={<AiImageSearchPage />} />
        <Route path="/store" element={<StorePage />} />
        <Route path="/replenishment" element={<ReplenishmentPage />} />
        <Route path="/audit" element={<AuditPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
