package com.rootbridge.zhixiang.documenttool.api;

import com.rootbridge.zhixiang.documenttool.api.dto.ExtractResponse;
import com.rootbridge.zhixiang.documenttool.api.dto.TextSplitRequest;
import com.rootbridge.zhixiang.documenttool.service.DocumentProcessService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 内部工具：文档提取与切块接口（经网关鉴权 + AdminRoleFilter 角色核验） */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DocumentToolController {

    private final DocumentProcessService service;

    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
        return ApiResponse.ok(Map.of("status", "UP", "service", "document-tool"));
    }

    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config() {
        return ApiResponse.ok(service.describeConfig());
    }

    @PostMapping(value = "/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ExtractResponse> extract(
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "mode", required = false) String mode,
            @RequestParam(value = "strategy", required = false) String strategy,
            @RequestParam(value = "chunkSize", required = false) Integer chunkSize,
            @RequestParam(value = "chunkOverlap", required = false) Integer chunkOverlap,
            @RequestParam(value = "separators", required = false) List<String> separators,
            @RequestParam(value = "normalize", required = false) Boolean normalize,
            @RequestParam(value = "includeFullText", required = false) Boolean includeFullText) {
        return ApiResponse.ok(service.processFile(file, mode, strategy, chunkSize, chunkOverlap,
                separators, normalize, includeFullText));
    }

    @PostMapping(value = "/extract/text", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<ExtractResponse> splitText(@RequestBody TextSplitRequest request) {
        return ApiResponse.ok(service.processText(request.getText(), request.getMode(), request.getStrategy(),
                request.getChunkSize(), request.getChunkOverlap(), request.getSeparators(),
                request.getNormalize(), request.getIncludeFullText()));
    }
}
