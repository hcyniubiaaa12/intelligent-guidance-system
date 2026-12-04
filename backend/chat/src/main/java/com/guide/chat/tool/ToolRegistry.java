package com.guide.chat.tool;

import com.guide.llm.client.ToolDefinition;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工具注册表：按名字解析实现、向模型暴露定义。
 *
 * <p>工具实现都是 chat 侧 bean；llm 适配层只看到 {@link ToolDefinition} 纯数据，不认识实现。
 * 工单 05 的 {@code recent_visits} 只需新增一个 {@link AgentTool} bean，这里自动收编。
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool> byName;

    public ToolRegistry(List<AgentTool> tools) {
        Map<String, AgentTool> map = new LinkedHashMap<>();
        for (AgentTool tool : tools) {
            map.put(tool.name(), tool);
        }
        // 保留注册顺序：工具定义列表的稳定顺序对提示词缓存与评测对比有意义
        this.byName = Collections.unmodifiableMap(map);
    }

    /** 给模型的工具定义列表（顺序即注册顺序） */
    public List<ToolDefinition> definitions() {
        return byName.values().stream().map(AgentTool::definition).toList();
    }

    /** 给模型的工具定义列表，排除指定工具（如代挂已提交后同轮后续调用撤下 {@code register_dept}） */
    public List<ToolDefinition> definitionsExcluding(String excludedName) {
        if (excludedName == null) {
            return definitions();
        }
        return byName.entrySet().stream()
                .filter(e -> !excludedName.equals(e.getKey()))
                .map(e -> e.getValue().definition())
                .toList();
    }

    /** 按名字取实现；未注册返回 null（由循环写 error 轨迹并回错误结果） */
    public AgentTool find(String name) {
        return name == null ? null : byName.get(name);
    }

    public Set<String> names() {
        return byName.keySet();
    }
}
