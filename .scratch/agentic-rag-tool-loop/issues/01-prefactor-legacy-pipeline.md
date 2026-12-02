# 01: Prefactor：抽出旧链路"检索 → 生成 → 解析"入口

**What to build:** 用户可见行为完全不变。把现有导诊轮次内部的检索、生成、解析抽成一个可复用入口，让后续 agent 循环与降级路径能直接调用同一段旧链路，而不是复制一份。这是"先让改动容易，再做改动"的前置整理。

**Blocked by:** None (can start immediately)

**Status:** resolved

## Comments

### resolved 2026-12-02

实现完成并合入 `feat/agentic-rag-tool-loop`（提交 `eda5f46` / `eb2542b`）。`LegacyGuidePipeline.run(userId, session, content, parts, emitter)` 为旧链路唯一入口，会话状态机/敏感词/规则门槛留在 `ChatService`；chat 128 例全绿，行为与改动前逐字一致（后续 09 的快照测试继续钉住）。

- [ ] 旧链路的检索、生成、解析可由单一入口复用；agent 降级路径能调用它
- [ ] 现有导诊分支、SSE 事件顺序、追问/资料回答/结论行为与今天一致
- [ ] 现有单测全绿；不新增表、不改接口、不加配置
