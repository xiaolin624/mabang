package com.mabang.identity;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 演示身份接口：公开列出五个固定操作人；/api/me 返回服务端由请求头推导出的角色与只读状态。
 */
@RestController
@RequestMapping("/api")
public class OperatorController {

    private final OperatorRepository operatorRepository;

    public OperatorController(OperatorRepository operatorRepository) {
        this.operatorRepository = operatorRepository;
    }

    public record OperatorView(String id, String name, String role, String roleLabel, String jobTitle,
                               boolean readOnly, String description) {
        static OperatorView from(DemoOperator operator) {
            return new OperatorView(
                    operator.id(),
                    operator.name(),
                    operator.role().name(),
                    operator.role().getLabel(),
                    operator.jobTitle(),
                    operator.readOnly(),
                    operator.role().getDescription());
        }
    }

    @GetMapping("/operators")
    public Map<String, Object> operators() {
        List<OperatorView> items = operatorRepository.findAll().stream().map(OperatorView::from).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        return body;
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest request) {
        OperatorContext context = OperatorContext.require(request);
        DemoOperator operator = context.operator();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("operator", OperatorView.from(operator));
        body.put("role", operator.role().name());
        body.put("roleLabel", operator.role().getLabel());
        body.put("readOnly", operator.readOnly());
        List<String> permissions = new ArrayList<>(List.of(
                "CATALOG_VIEW", "AUDIT_VIEW", "OVERVIEW_VIEW", "TIMELINE_VIEW", "STORE_VIEW",
                "REPLENISHMENT_VIEW", "SOURCING_VIEW", "PURCHASE_ORDER_VIEW", "FINANCE_VIEW",
                "WAREHOUSE_RECEIPT_VIEW"));
        if (operator.role() == Role.PURCHASER) {
            permissions.add("REPLENISHMENT_OVERRIDE");
            permissions.add("AI_IMAGE_SEARCH");
            permissions.add("SOURCE_CONFIRM");
            permissions.add("OFFER_BIND");
            permissions.add("SKU_CREATE_FROM_OFFER");
            permissions.add("PURCHASE_ORDER_CREATE");
            permissions.add("SIMULATE_PLATFORM_ORDER");
            permissions.add("PULL_PLATFORM_ORDER");
            permissions.add("CREATE_SHIPMENT_BATCH");
            permissions.add("CREATE_SHORT_DISCREPANCY");
            permissions.add("PROCESS_DISCREPANCY");
        }
        if (operator.role() == Role.WAREHOUSE) {
            permissions.add("CONFIRM_WAREHOUSE_RECEIPT");
            permissions.add("CONFIRM_WAREHOUSE_ACCEPTANCE");
            permissions.add("CONFIRM_WAREHOUSE_LISTING");
        }
        if (operator.role() == Role.FINANCE) {
            permissions.add("CONFIRM_REFUND_ARRIVAL");
        }
        body.put("permissions", permissions);
        body.put("roleSource", "SERVER_DERIVED_FROM_OPERATOR");
        return body;
    }
}
