package com.mabang.store;

import com.mabang.store.StoreDtos.StoreOverviewView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模拟店铺只读接口：五个角色均可查看；店铺不提供下单、付款、占用库存或发运动作。
 */
@RestController
@RequestMapping("/api/store")
public class StoreController {

    private final StoreService storeService;

    public StoreController(StoreService storeService) {
        this.storeService = storeService;
    }

    @GetMapping("/overview")
    public StoreOverviewView overview() {
        return storeService.overview();
    }
}
