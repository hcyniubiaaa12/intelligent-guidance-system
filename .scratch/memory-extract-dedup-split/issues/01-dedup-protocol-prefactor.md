# 01: 判重协议与解析能力（预构）

**What to build:** 在 production 仍走现有单调用路径的前提下，新增独立的记忆判重契约与解析能力：输入是两份分开编号的清单（待判条目 1..N、生效旧记忆 1..M），输出每条一个结论（`item` / `action` / `target`）。解析器只认这三个字段；value、额外条目、未知字段一律忽略；缺失、越界、重复、跨组、非法 action 的结论标记为不可用。完成后，下一步切换编排时无需同时重写协议。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `memory-dedup` 提示词存在，包含「待判条目」与「生效旧记忆」两个占位符，并写清 `item` / `action` / `target`、同组限制、update 仅在明确同一件事、拿不准 new、禁止回写内容。
- [ ] 启动时的占位符完整性校验覆盖新提示词；缺占位符即启动失败。
- [ ] 解析器只接受 `item` / `action` / `target`；value、额外条目、未知字段被忽略，不产生任何内容。
- [ ] 缺失 item 结论、item 越界或重复、action 非法、update 缺合法 target、target 跨组，均标记为不可用，不静默补默认值。
- [ ] 单元测试与提示词协议测试覆盖上述契约；现有生产链路行为不变。
- [ ] 不新增 `single|split` 或其它运行模式开关；编译与测试全绿。
