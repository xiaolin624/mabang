package com.mabang.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 前端 SPA 深链回退：构建后的 React 路由由后端同源托管，直接访问或刷新 /catalog、/audit 等路径时
 * 转发到 index.html，由前端路由接管。
 */
@Controller
public class SpaController {

    @GetMapping({"/catalog", "/catalog/**", "/sources", "/sources/**", "/store", "/store/**",
            "/overview", "/overview/**", "/timeline", "/timeline/**",
            "/replenishment", "/replenishment/**",
            "/ai-search", "/ai-search/**", "/sourcing", "/sourcing/**", "/audit", "/audit/**",
            "/purchase-orders", "/purchase-orders/**", "/finance", "/finance/**",
            "/warehouse", "/warehouse/**"})
    public String forwardToIndex() {
        return "forward:/index.html";
    }
}
