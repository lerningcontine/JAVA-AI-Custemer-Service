package com.rootbridge.zhixiang.documenttool.extractor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 按扩展名路由提取器 */
@Component
@RequiredArgsConstructor
public class ExtractorRegistry {

    private final List<DocumentExtractor> extractors;

    private Map<String, DocumentExtractor> buildIndex() {
        Map<String, DocumentExtractor> index = new LinkedHashMap<>();
        for (DocumentExtractor extractor : extractors) {
            for (String ext : extractor.supportedExtensions()) {
                index.put(ext.toLowerCase(Locale.ROOT), extractor);
            }
        }
        return index;
    }

    public Set<String> supportedExtensions() {
        return Set.copyOf(buildIndex().keySet());
    }

    public DocumentExtractor get(String extension) {
        if (extension == null) {
            return null;
        }
        return buildIndex().get(extension.toLowerCase(Locale.ROOT).replace(".", ""));
    }

    public List<String> backendNames() {
        List<String> names = new ArrayList<>();
        for (DocumentExtractor extractor : extractors) {
            names.add(String.join("/", extractor.supportedExtensions()) + " -> " + extractor.backendName());
        }
        return names;
    }
}
