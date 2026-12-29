package com.mabang.replenishment;

import com.mabang.identity.OperatorContext;
import com.mabang.replenishment.ReplenishmentDtos.OverrideResult;
import com.mabang.replenishment.ReplenishmentDtos.OverrideRequest;
import com.mabang.replenishment.ReplenishmentDtos.SuggestionListResponse;
import com.mabang.replenishment.ReplenishmentDtos.SuggestionView;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 补货建议读取接口：五个角色均可查看；当前仅主内部 SKU 进入补货告警。
 */
@RestController
@RequestMapping("/api/replenishment")
public class ReplenishmentController {

    private final ReplenishmentService replenishmentService;

    public ReplenishmentController(ReplenishmentService replenishmentService) {
        this.replenishmentService = replenishmentService;
    }

    @GetMapping("/suggestions")
    public SuggestionListResponse suggestions() {
        return replenishmentService.listSuggestions();
    }

    @GetMapping("/suggestions/{skuCode}")
    public SuggestionView suggestion(@PathVariable String skuCode) {
        return replenishmentService.suggestion(skuCode);
    }

    @PostMapping("/suggestions/{skuCode}/override")
    public OverrideResult override(@PathVariable String skuCode, @RequestBody OverrideRequest request,
                                   HttpServletRequest httpRequest) {
        OperatorContext context = OperatorContext.require(httpRequest);
        return replenishmentService.override(context, skuCode, request, httpRequest.getRequestURI());
    }
}
