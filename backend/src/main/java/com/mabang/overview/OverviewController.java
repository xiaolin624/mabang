package com.mabang.overview;

import com.mabang.overview.OverviewDtos.OverviewView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * T13 老板总览只读接口：五个演示角色均可读取（老板/店铺只读），无任何写入口。
 * 总览数值全部由服务端从真实业务事实派生，下钻路径指向具体 SKU、采购单、差异、店铺或时间线。
 */
@RestController
@RequestMapping("/api")
public class OverviewController {

    private final OverviewService overviewService;

    public OverviewController(OverviewService overviewService) {
        this.overviewService = overviewService;
    }

    @GetMapping("/overview")
    public OverviewView overview() {
        return overviewService.overview();
    }
}
