package com.rootbridge.zhixiang.documenttool.service;

import com.rootbridge.zhixiang.documenttool.api.dto.ExtractResponse;
import com.rootbridge.zhixiang.documenttool.api.dto.ExtractResponse.ChunkVO;
import com.rootbridge.zhixiang.documenttool.chunker.Chunk;
import com.rootbridge.zhixiang.documenttool.chunker.ChunkStrategy;
import com.rootbridge.zhixiang.documenttool.chunker.OverlapWindowSplitter;
import com.rootbridge.zhixiang.documenttool.chunker.RecursiveSymbolSplitter;
import com.rootbridge.zhixiang.documenttool.chunker.SplitOptions;
import com.rootbridge.zhixiang.documenttool.chunker.TextNormalizer;
import com.rootbridge.zhixiang.documenttool.config.DocumentToolProperties;
import com.rootbridge.zhixiang.documenttool.extractor.DocumentExtractor;
import com.rootbridge.zhixiang.documenttool.extractor.ExtractionException;
import com.rootbridge.zhixiang.documenttool.extractor.ExtractResult;
import com.rootbridge.zhixiang.documenttool.extractor.ExtractorRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/** 提取与切块编排：先按处理类型区分只提取/提取并切块，再按切块策略分发 */
@Service
@RequiredArgsConstructor
public class DocumentProcessService {

    private final ExtractorRegistry registry;
    private final RecursiveSymbolSplitter recursiveSplitter;
    private final OverlapWindowSplitter overlapSplitter;
    private final DocumentToolProperties properties;

    public ExtractResponse processFile(MultipartFile file, String mode, String strategy,
                                       Integer chunkSize, Integer chunkOverlap,
                                       List<String> separators, Boolean normalize, Boolean includeFullText) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请上传非空文件");
        }
        if (file.getSize() > properties.getMaxFileSize()) {
            throw new IllegalArgumentException("文件大小超过上限 " + (properties.getMaxFileSize() / 1024 / 1024) + "MB");
        }
        ProcessMode processMode = ProcessMode.from(mode);
        ChunkStrategy chunkStrategy = ChunkStrategy.from(strategy);
        String fileName = file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename();
        String ext = extensionOf(fileName);
        DocumentExtractor extractor = registry.get(ext);
        if (extractor == null) {
            throw new IllegalArgumentException("不支持的文件类型 ." + ext
                    + "，当前支持：" + String.join(", ", registry.supportedExtensions()));
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new ExtractionException("读取上传文件失败：" + e.getMessage(), e);
        }
        long start = System.currentTimeMillis();
        ExtractResult extracted = extractor.extract(bytes, fileName);
        return buildResponse(fileName, ext, bytes.length, extracted.getExtractor(), extracted.getText(),
                extracted.getBlockCount(), processMode, chunkStrategy, chunkSize, chunkOverlap,
                separators, normalize, includeFullText, extracted.getWarnings(), start);
    }

    public ExtractResponse processText(String text, String mode, String strategy,
                                       Integer chunkSize, Integer chunkOverlap,
                                       List<String> separators, Boolean normalize, Boolean includeFullText) {
        if (text == null) {
            throw new IllegalArgumentException("text 不能为空");
        }
        long start = System.currentTimeMillis();
        return buildResponse("粘贴文本", "text", text.getBytes().length, "直接文本输入", text, 1,
                ProcessMode.from(mode), ChunkStrategy.from(strategy), chunkSize, chunkOverlap,
                separators, normalize, includeFullText, new ArrayList<>(), start);
    }

    public Map<String, Object> describeConfig() {
        return Map.ofEntries(
                Map.entry("supportedExtensions", registry.supportedExtensions()),
                Map.entry("backends", registry.backendNames()),
                Map.entry("modes", List.of(ProcessMode.EXTRACT_ONLY.getCode(), ProcessMode.EXTRACT_AND_CHUNK.getCode())),
                Map.entry("strategies", List.of(ChunkStrategy.RECURSIVE_SYMBOL.getCode(), ChunkStrategy.OVERLAP_WINDOW.getCode())),
                Map.entry("defaultMode", properties.getDefaultMode().getCode()),
                Map.entry("defaultStrategy", properties.getDefaultStrategy().getCode()),
                Map.entry("defaultChunkSize", properties.getDefaultChunkSize()),
                Map.entry("defaultChunkOverlap", properties.getDefaultChunkOverlap()),
                Map.entry("minChunkSize", properties.getMinChunkSize()),
                Map.entry("maxChunkSize", properties.getMaxChunkSize()),
                Map.entry("defaultSeparators", properties.getSeparators()),
                Map.entry("maxFileSizeMb", properties.getMaxFileSize() / 1024 / 1024),
                Map.entry("defaultNormalize", properties.isDefaultNormalize()),
                Map.entry("allowedRoles", properties.getAuth().getAllowedRoles())
        );
    }

    private ExtractResponse buildResponse(String fileName, String ext, long sizeBytes, String extractor,
                                          String rawText, int blockCount, ProcessMode mode, ChunkStrategy strategy,
                                          Integer reqChunkSize, Integer reqChunkOverlap, List<String> separators,
                                          Boolean normalize, Boolean includeFullText,
                                          List<String> warnings, long startMs) {
        int size = resolveChunkSize(reqChunkSize);
        int overlap = resolveChunkOverlap(reqChunkOverlap, size);
        boolean doNormalize = normalize == null ? properties.isDefaultNormalize() : normalize;
        boolean includeFull = includeFullText == null ? properties.isDefaultIncludeFullText() : includeFullText;
        List<String> effectiveSeparators = separators == null || separators.isEmpty()
                ? properties.getSeparators() : separators;

        List<Chunk> chunks = List.of();
        if (mode == ProcessMode.EXTRACT_AND_CHUNK) {
            SplitOptions options = new SplitOptions(size, overlap, effectiveSeparators, doNormalize);
            chunks = strategy == ChunkStrategy.OVERLAP_WINDOW
                    ? overlapSplitter.split(rawText, options)
                    : recursiveSplitter.split(rawText, options);
        }
        String fullText = null;
        if (includeFull || mode == ProcessMode.EXTRACT_ONLY) {
            fullText = doNormalize ? TextNormalizer.normalize(rawText) : rawText;
        }

        List<ChunkVO> vos = chunks.stream()
                .map(c -> new ChunkVO(c.index(), c.start(), c.end(), c.length(), c.text()))
                .toList();
        ExtractResponse response = new ExtractResponse();
        response.setFileName(fileName);
        response.setFileType(ext);
        response.setSizeBytes(sizeBytes);
        response.setExtractor(extractor);
        response.setMode(mode.getCode());
        response.setStrategy(mode == ProcessMode.EXTRACT_ONLY ? null : strategy.getCode());
        response.setCharCount(rawText.length());
        response.setBlockCount(blockCount);
        response.setChunkSize(size);
        response.setChunkOverlap(overlap);
        response.setSeparators(effectiveSeparators);
        response.setNormalized(doNormalize);
        response.setChunkCount(chunks.size());
        response.setChunks(vos);
        response.setFullText(fullText);
        response.setWarnings(new ArrayList<>(warnings));
        response.setElapsedMs(System.currentTimeMillis() - startMs);
        return response;
    }

    private int resolveChunkSize(Integer requested) {
        int size = requested == null ? properties.getDefaultChunkSize() : requested;
        return Math.max(properties.getMinChunkSize(), Math.min(properties.getMaxChunkSize(), size));
    }

    private int resolveChunkOverlap(Integer requested, int chunkSize) {
        int overlap = requested == null ? properties.getDefaultChunkOverlap() : requested;
        return Math.max(0, Math.min(chunkSize - 1, overlap));
    }

    public static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 || dot == fileName.length() - 1 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
