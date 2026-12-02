# 08: 文档与进度同步

**What to build:** 把最终行为写回基线文档与进度：依赖边界改写；链路 A 架构册新增 agent 循环、工具、预算、失败矩阵、SSE 事件；数据库设计登记工具轨迹表与枚举、证据快照新节点；进度三节与施工日志更新。

**Blocked by:** 03 (单轮 agent 循环), 04 (全量上下文回放), 05 (recent_visits 工具), 06 (安全下限与兜底), 07 (评测 harness), 09 (提示词缓存布局与精简)

**Status:** resolved

## Comments

### resolved 2026-12-02

实现完成并合入 `feat/agentic-rag-tool-loop`（提交 `4205996`；另含 `2dd5cf9` 迁移脚本）。AGENTS.md 依赖边界改写 + agent 校验项；链路 A 架构册补回放/recent_visits/失败矩阵/评测/提示词布局；数据库设计升 v1.0（chat_tool_trace + agent_trace + 迁移指针）；进度三节与施工日志回写；`.claude/rules/` 与总册核对无过时。子代理因模型故障中断一次，由主会话接手完成；全量后端 `mvn -B test` 1516 例（修后 1534）全绿。

- [ ] `CLAUDE.md` 依赖边界条目改写为"chat 不直连向量库/ES；模型只经 llm 适配层；检索只经 rag"
- [ ] 链路 A 架构册补充循环时序、工具、预算、失败矩阵、SSE 事件
- [ ] 数据库设计登记工具轨迹表、状态枚举、证据快照 `agent_trace` 节点
- [ ] `进度.md` 总览/已知坑/下一步与施工日志回写
- [ ] `.claude/rules/` 全量检查是否过时并同步；后端编译与测试通过
