import { useEffect, useState } from 'react';
import { FileImageOutlined } from '@ant-design/icons';

interface ProductImageProps {
  src: string | null | undefined;
  alt: string;
  cached: boolean;
  className?: string;
  compact?: boolean;
}

/**
 * 真实商品图：只显示已缓存的真实图片；缺失或加载失败时明确标注“图片未缓存”，不使用替代图。
 */
export function ProductImage({ src, alt, cached, className, compact }: ProductImageProps) {
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    setFailed(false);
  }, [src]);

  if (!cached || failed || !src) {
    return (
      <div
        className={`image-missing ${compact ? 'compact' : ''}`}
        role="img"
        aria-label={`${alt}（图片未缓存）`}
      >
        <FileImageOutlined />
        <span className="image-missing-text">图片未缓存</span>
        {!compact && <span className="image-missing-note">真实源图不可用，未使用替代图</span>}
      </div>
    );
  }

  return (
    <img
      className={className}
      src={src}
      alt={alt}
      loading="lazy"
      onError={() => setFailed(true)}
    />
  );
}
