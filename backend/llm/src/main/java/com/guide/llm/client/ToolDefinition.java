package com.guide.llm.client;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工具定义（纯数据，适配层不认识工具实现）。
 *
 * @param name        工具名，模型调用时回传
 * @param description 给模型看的能力说明
 * @param parameters  JSON Schema 参数定义
 */
public record ToolDefinition(String name, String description, Map<String, Object> parameters) {

    public ToolDefinition {
        parameters = parameters == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    /** 构造一个 function 类型工具定义 */
    public static ToolDefinition function(String name, String description, Map<String, Object> parameters) {
        return new ToolDefinition(name, description, parameters);
    }
}
