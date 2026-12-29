import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Alert, Button, Input, Modal } from 'antd';
import {
  ArrowRightOutlined,
  ExportOutlined,
  InfoCircleOutlined,
  SafetyCertificateOutlined,
  ShopOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import { apiPost, asApiError, type ApiRequestError } from '../api/client';
import type { Offer, SkuCreationResult } from '../api/types';
import { DataSourceTag } from './DataSourceTag';
import { ProductImage } from './ProductImage';

/**
 * 采购人工从一条真实 1688 货源创建新的内部 SKU（T3）。
 * 不由 AI 自动完成：弹窗展示保留的标题、链接、图片、价格、起订量与供应商，采购明确点击后才调用建档接口。
 */
export function CreateSkuFromOfferModal({
  open,
  offer,
  operatorId,
  onCancel,
  onCreated,
}: {
  open: boolean;
  offer: Offer | null;
  operatorId: string | null;
  onCancel: () => void;
  onCreated: (result: SkuCreationResult) => void;
}) {
  const [name, setName] = useState('');
  const [category, setCategory] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<ApiRequestError | null>(null);
  const [created, setCreated] = useState<SkuCreationResult | null>(null);

  useEffect(() => {
    if (open) {
      setName('');
      setCategory('');
      setSubmitting(false);
      setError(null);
      setCreated(null);
    }
  }, [open, offer?.offerId]);

  if (!offer) {
    return null;
  }

  const handleCreate = async () => {
    if (!operatorId || submitting) {
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      const result = await apiPost<SkuCreationResult>('/api/sourcing/skus/from-offer', operatorId, {
        offerId: offer.offerId,
        name: name.trim() ? name.trim() : undefined,
        category: category.trim() ? category.trim() : undefined,
      });
      setCreated(result);
    } catch (requestError) {
      setError(asApiError(requestError));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      open={open}
      title="从真实 1688 货源创建内部 SKU"
      width={760}
      footer={null}
      onCancel={() => {
        if (!submitting) {
          onCancel();
        }
      }}
    >
      <div className="create-sku-modal">
        <Alert
          type="warning"
          showIcon
          icon={<SafetyCertificateOutlined />}
          message="人工建档，不由 AI 自动完成"
          description="只有采购明确点击“确认创建内部 SKU”后才会创建；创建只写内部目录与货源绑定并进入审计，不创建采购单，不修改库存、预付款、成本或退款。"
        />

        <div className="create-sku-offer" aria-label={`待建档真实货源 ${offer.offerId}`}>
          <div className="create-sku-thumb">
            <ProductImage compact src={offer.imagePath} alt={offer.title} cached={offer.imageCached} />
          </div>
          <div className="create-sku-info">
            <div className="ai-card-tags">
              <DataSourceTag kind={offer.dataSource} label={offer.dataSourceLabel} />
              <span className="pill pill-ghost">平台商品 ID · <span className="mono">{offer.offerId}</span></span>
              <span className="pill pill-ghost">将由系统保留标题、链接、图片、价格、起订量与供应商</span>
            </div>
            <h3 className="offer-title">{offer.title}</h3>
            <div className="offer-supplier">
              <ShopOutlined />
              <span aria-label={`待建档货源供应商 ${offer.supplier.name}`}>{offer.supplier.name}</span>
              <span className="meta-sep">·</span>
              <span>平台年限：{offer.supplier.yearsOnPlatformMissing ? '未提供' : offer.supplier.yearsOnPlatformDisplay}</span>
            </div>
            <div className="create-sku-facts">
              <span>
                <span className="fact-label">列表展示价</span>
                <strong aria-label="待建档货源列表展示价">{offer.listPrice === null ? '未提供' : `¥${offer.listPrice}`}</strong>
              </span>
              <span>
                <span className="fact-label">起订量</span>
                <strong aria-label="待建档货源起订量">
                  {offer.moqMissing ? `未提供（原文：${offer.moqText ?? '未展示'}）` : offer.moqLabel}
                </strong>
              </span>
            </div>
            <div className="create-sku-source">
              <a href={offer.url} target="_blank" rel="noopener noreferrer" className="external-link">
                1688 原始链接 <ExportOutlined />
              </a>
              <span className="mini-note">
                快照 <span className="mono">{offer.provenance.snapshotId}</span> · 原始页{' '}
                <span className="mono">{offer.provenance.rawFile}</span>
              </span>
            </div>
          </div>
        </div>

        {created ? (
          <>
            <Alert
              type="success"
              showIcon
              message={`已创建内部 SKU ${created.skuCode}`}
              description={
                <div className="create-sku-created">
                  <div>{created.message}</div>
                  <div className="create-sku-links">
                    <Link to={`/catalog/skus/${encodeURIComponent(created.skuCode)}`} className="text-link">
                      查看新内部 SKU <ArrowRightOutlined />
                    </Link>
                    <Link
                      to={`/sourcing?sku=${encodeURIComponent(created.skuCode)}`}
                      className="text-link"
                    >
                      查看供应商比较与确认货源 <ArrowRightOutlined />
                    </Link>
                  </div>
                </div>
              }
            />
            <div className="create-sku-actions">
              <Button
                type="primary"
                onClick={() => {
                  onCreated(created);
                  onCancel();
                }}
              >
                完成
              </Button>
            </div>
          </>
        ) : (
          <>
            <div className="create-sku-form">
              <label className="override-field create-sku-field">
                <span>内部 SKU 名称（可选；留空则保留真实货源标题）</span>
                <Input
                  aria-label="内部 SKU 名称"
                  value={name}
                  onChange={(event) => setName(event.target.value)}
                  placeholder={offer.title}
                  maxLength={400}
                  disabled={submitting}
                />
              </label>
              <label className="override-field create-sku-field">
                <span>内部分类（可选；留空则为“待分类”）</span>
                <Input
                  aria-label="内部分类"
                  value={category}
                  onChange={(event) => setCategory(event.target.value)}
                  placeholder="待分类"
                  maxLength={60}
                  disabled={submitting}
                />
              </label>
            </div>
            <div className="create-sku-note">
              <InfoCircleOutlined />
              <span>
                未可靠匹配时由采购人工核对来源；创建不会修改原始 1688 货源，也不会由 AI 自动确认。
              </span>
            </div>
            {error && (
              <div className="override-error" role="alert">
                <WarningOutlined /> {error.message}（{error.code}）
              </div>
            )}
            <div className="create-sku-actions">
              <Button onClick={onCancel} disabled={submitting}>
                取消
              </Button>
              <Button
                type="primary"
                loading={submitting}
                disabled={!operatorId}
                onClick={() => {
                  void handleCreate();
                }}
              >
                确认创建内部 SKU
              </Button>
            </div>
          </>
        )}
      </div>
    </Modal>
  );
}
