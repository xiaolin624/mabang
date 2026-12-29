package com.mabang.sourcing;

import com.fasterxml.jackson.databind.JsonNode;
import com.mabang.identity.OperatorContext;
import com.mabang.sourcing.SourcingDtos.ComparisonView;
import com.mabang.sourcing.SourcingDtos.BindingResult;
import com.mabang.sourcing.SourcingDtos.ConfirmationResult;
import com.mabang.sourcing.SourcingDtos.SkuCreationResult;
import com.mabang.sourcing.SourcingService.WeightOverride;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * T3 供应商比较、货源确认、绑定与从真实货源创建内部 SKU。
 * 比较/推荐为只读建议；确认、绑定与建档只允许采购角色并写入审计。
 */
@RestController
@RequestMapping("/api/sourcing")
public class SourcingController {

    private final SourcingService sourcingService;

    public SourcingController(SourcingService sourcingService) {
        this.sourcingService = sourcingService;
    }

    @GetMapping("/skus/{skuCode}/comparison")
    public ComparisonView comparison(
            @PathVariable String skuCode,
            @RequestParam(required = false) Integer quantity,
            @RequestParam(required = false) Integer weightPrice,
            @RequestParam(required = false) Integer weightLeadTime,
            @RequestParam(required = false) Integer weightQuality,
            @RequestParam(required = false) Integer weightPlatformYears) {
        return sourcingService.comparison(skuCode, quantity,
                new WeightOverride(weightPrice, weightLeadTime, weightQuality, weightPlatformYears));
    }

    @PostMapping("/skus/{skuCode}/confirm")
    public ConfirmationResult confirm(@PathVariable String skuCode,
                                      @RequestBody(required = false) JsonNode body,
                                      HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return sourcingService.confirm(context, skuCode, body, httpRequest.getRequestURI());
    }

    @PostMapping("/skus/{skuCode}/offers/{offerId}/bind")
    public BindingResult bind(@PathVariable String skuCode, @PathVariable String offerId,
                              HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return sourcingService.bind(context, skuCode, offerId, httpRequest.getRequestURI());
    }

    @PostMapping("/skus/from-offer")
    public SkuCreationResult createSkuFromOffer(@RequestBody(required = false) JsonNode body,
                                                HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return sourcingService.createSkuFromOffer(context, body, httpRequest.getRequestURI());
    }
}
