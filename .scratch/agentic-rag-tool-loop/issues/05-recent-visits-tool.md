# 05: recent_visits 工具

**What to build:** 患者问复诊、上次挂号、既往就诊相关问题时，模型可调用工具拿到**本人**最近已挂号的导诊记录（时间、推荐科室、实际科室、是否采纳推荐），并据此给出连贯回答；不能跨用户，不接受模型传入用户标识；没有记录时正常回答。工具不含医生、号源、时段，系统仍不做预约。

**Blocked by:** 03 (单轮 agent 循环 + rag_search + 工具轨迹 + SSE)

**Status:** resolved

## Comments

### resolved 2026-12-02

实现完成并合入 `feat/agentic-rag-tool-loop`（提交 `4fe1450`）。`RecentVisitsTool`：userId 服务端注入（模型传参忽略）、SQL 限定本人已挂号记录（`actual_dept_id IS NOT NULL`、两表 deleted=0、created_at DESC、limit 1–3 默认 2）、返回时间/推荐/实际科室/是否采纳，不含医生号源时段；prompts.yml 仅删"尚未开放"一句。RecentVisitsToolTest 9 例 + loop 测试 1 例。live smoke c081 验证调用成功。

- [ ] 只返回当前登录用户本人、已挂号的导诊记录，数量 1–3 可控
- [ ] 返回时间、推荐科室、实际科室、是否采纳；不含医生、号源、时段
- [ ] 用户标识由服务端注入，模型参数无法指定；跨用户数据不可见
- [ ] 无记录、参数越界时正常回答；调用轨迹落库
- [ ] 与检索工具混用时能正常完成回答
