package com.mabang.catalog;

import com.mabang.catalog.CatalogDtos.CatalogSummary;
import com.mabang.catalog.CatalogDtos.OfferDetail;
import com.mabang.catalog.CatalogDtos.OfferView;
import com.mabang.catalog.CatalogDtos.SkuDetail;
import com.mabang.catalog.CatalogDtos.SkuListItem;
import com.mabang.common.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商品与货源目录（只读）。所有金额与数量口径来自服务端，不在前端重复计算业务规则。
 */
@RestController
@RequestMapping("/api/catalog")
public class CatalogController {

    private final CatalogService catalogService;

    public CatalogController(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/summary")
    public CatalogSummary summary() {
        return catalogService.summary();
    }

    @GetMapping("/skus")
    public CatalogDtos.SkuPage skus(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String source,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return catalogService.listSkus(keyword, category, source, page, size);
    }

    @GetMapping("/skus/{skuCode}")
    public SkuDetail sku(@PathVariable String skuCode) {
        return catalogService.skuDetail(skuCode);
    }

    @GetMapping("/offers")
    public PageResponse<OfferView> offers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String source,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return catalogService.listOffers(keyword, category, source, page, size);
    }

    @GetMapping("/offers/{offerId}")
    public OfferDetail offer(@PathVariable String offerId) {
        return catalogService.offerDetail(offerId);
    }
}
