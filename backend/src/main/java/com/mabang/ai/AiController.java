package com.mabang.ai;

import com.mabang.ai.AiDtos.AiStatusView;
import com.mabang.ai.AiDtos.ImageSearchResult;
import com.mabang.identity.OperatorContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 本地 AI 以图找货接口：状态查询与上传检索。检索为采购动作，只返回候选与证据。
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiSearchService searchService;

    public AiController(AiSearchService searchService) {
        this.searchService = searchService;
    }

    @GetMapping("/status")
    public AiStatusView status() {
        return searchService.status();
    }

    @PostMapping("/image-search")
    public ImageSearchResult imageSearch(@RequestParam(value = "image", required = false) MultipartFile image,
                                         HttpServletRequest request) {
        OperatorContext context = OperatorContext.require(request);
        return searchService.search(context, image);
    }
}
