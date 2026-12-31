# Agent Checkpoint：患者端“随时暂停、无感续诊”业务与架构说明

> **文档定位**：本文面向技术评审、架构复盘与交接理解，从**业务动机、系统架构、状态机与边界防线**讲清患者端 Agent Checkpoint（断点暂停与续诊）是怎么设计的，只讲关键设计代码与取舍原因，不逐行复述实现。

---

## 1. 为什么要做 Checkpoint？（业务痛点）

智能导诊不是“一问一答”的普通聊天，而是一个会多次检索知识库、调取复诊记录、甚至受托**代挂号**的多步推理过程（单轮最长允许 **6 次**模型往返、**30 秒**硬预算）。没有 Checkpoint 之前，患者端面对三个真实痛点：

1. **停不住，只能硬等或强杀**：患者发现自己说漏了过敏史、写错了症状部位，或者等得太久想打断，传统 SSE 聊天最多只能在前端把连接断掉——前端表面停了，**后端线程还在继续调模型、耗 Token，甚至可能继续往下执行工具**。
2. **停了就废，必须重头再来**：一旦中止，已经查到的医学文献依据、跑过的复诊历史、写到一半的导诊建议全部作废；患者想让它“接着说”，模型完全不记得刚才讲到哪。
3. **写操作（代挂）不敢乱停**：系统支持对话内代挂（`register_dept`）。如果暂停信号正好撞上代挂瞬间，停得太粗暴会漏掉“已挂号成功但患者不知情”，甚至漏掉必须复述的**健康档案硬警报**；停得太晚又会违背患者取消意愿。

**Checkpoint 的核心业务目标**：
> 让患者在 Agent **思考、查资料、流式吐字**的任意时刻都能**秒级刹车**；把“刚才查到哪、说到哪、还剩多少步”原封不动存成一张**可恢复的导诊书签**；之后患者点一下「继续回答」（或发“继续/接着说”），就像接力棒交接一样从断点接着往下走——而如果患者直接提出新问题，旧断点自动让路作废。

---

## 2. 整体架构与设计原则

### 2.1 三条核心架构原则

1. **严格单向依赖，不把业务逻辑污染到底层**：
   取消信号靠 `common` 模块极简的 `CancelToken` 传递，沿 **`chat → llm → common`** 合法单向链路透传到底层流式 HTTP 客户端。`llm` 层只认识“令牌是否取消”，不感知会话、用户或断点业务。
2. **真源全部落 MySQL，不进 Redis**：
   遵循系统“Redis 只存登录态 JWT，其余业务状态一律落库”的红线，断点统一持久化在 `chat_checkpoint` 表。即使页面刷新、切换终端或服务端短暂重启，只要重新打开会话（`RecordService.sessionDetail`），就能看到未完成的暂停态并继续恢复。
3. **不污染既有聊天历史与知识检索**：
   - 未完成的半截回答在暂停时落库为普通助手消息并补上「（已暂停）」标记；如果患者什么字都没收到就暂停，则展示温和提示文案，避免空气泡。
   - **暂停轮不触发 `TurnCompletedEvent`**：也就是说，中途暂停的半成品轮次不会白白消耗本次会话的长期记忆抽取配额（`memory_extract_count`），也不会把半截对话拿去抽错档案。

### 2.2 端到端交互全景

```mermaid
sequenceDiagram
    participant U as 患者端 (Chat.vue / sse.js)
    participant API as ChatController / ChatService
    participant Reg as ActiveTurnRegistry & CancelToken
    participant Loop as AgentLoopService
    participant LLM as ChatModel / HttpJson
    participant DB as MySQL (chat_checkpoint 等)

    U->>API: POST /api/chat/message（发起问诊）
    API->>Reg: 写消息或领取断点前占用当前会话
    API->>Loop: 执行 Agent 循环
    Loop->>Reg: 启用本轮可取消的 CancelToken
    Loop->>LLM: 流式请求（传入 CancelToken）
    LLM-->>U: SSE 增量推送 delta / status / tool_result

    Note over U,Reg: 患者点击「暂停」（同一按钮由发送态切换为暂停态）
    U->>API: POST /api/chat/pause（并标记主动暂停后中止前端读取）
    API->>Reg: 按 sessionId 找到本轮 CancelToken，触发 cancel()
    Reg->>LLM: 回调立刻取消异步请求并关闭底层响应流
    LLM-->>Loop: 抛出 TurnPausedException（与网络报错彻底区分）

    Loop->>DB: saveCheckpointAndEmitPaused 保存断点（paused）与已输出片段
    Loop->>Reg: 先从活跃表注销本轮（防患者手快重连报 3003 忙）
    Loop-->>U: 推送 SSE 事件 paused（含 checkpointId / stage / partialText）

    Note over U,DB: 患者稍后点击「继续回答」或发送“继续”
    U->>API: POST /api/chat/message（携带 resumeCheckpointId 或纯继续短语）
    API->>DB: SQL CAS 原子抢占 paused → resuming
    API->>Loop: restore 断点上下文，从上次阶段接力执行
    Loop-->>U: 继续流式吐字并交付最终结论卡 / 挂号卡
    Loop->>DB: markCompleted 标记断点完结（completed）
```

---

## 3. 四大关键设计与关键代码精讲

### 3.1 难点一：怎么做到“秒停”，还不误判成网络故障？

如果只设置一个布尔标志 `volatile boolean cancelled`，那么当线程正在 `BufferedReader.readLine()` 死等大模型吐字时，要等好几秒甚至到超时才会醒来检查标志，患者体感就是“点了暂停没反应”。

**解法：抢先关流 + 异常精准分流**。
在发起流式请求时，往 `CancelToken` 注册一个“自毁动作”：一旦患者点暂停，`CancelToken.cancel()` 在锁外立刻同时干两件事——**取消 `CompletableFuture`、关闭底层 HTTP `InputStream`**。阻塞中的 `readLine()` 毫秒级收到 `IOException` 苏醒，而 `catch` 块第一件事不是报错，而是先看 `token.isCancelled()`。

```java
// backend/llm/src/main/java/com/guide/llm/support/HttpJson.java
CancelToken.Registration streamCancelReg = token.onCancel(() -> {
    future.cancel(true);
    closeQuietly(response.body()); // 直接关底层流，立刻唤醒阻塞在 readLine() 的线程
});
try (InputStream in = response.body();
     BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
    ...
    while ((line = reader.readLine()) != null) {
        token.throwIfCancelled();
        lastActivity.set(System.currentTimeMillis());
        lineConsumer.accept(line);
    }
} catch (IOException e) {
    if (token.isCancelled()) {
        // 关键分流：主动暂停抛出专用受控异常，绝不伪装成 LLM_CALL_FAILED 网络错误
        throw new TurnPausedException("当前导诊已暂停", e);
    }
    ...
}
```

**为什么要专门建 `ActiveTurnRegistry`？**
因为“发消息（SSE 长连接）”和“点暂停（`POST /api/chat/pause`）”是两个独立的 HTTP 请求。`ActiveTurnRegistry` 在内存中通过 `activeBySession` 按 `sessionId` 维护当前活跃轮次 `ActiveTurn`（保存 `turnId` 与 `CancelToken`，并核对请求归属用户）：
- 在会话归属校验后，Agent 和旧链路都要先取得会话的执行权，再取回归档、写发言、处理规则追问或领取断点。第二页同时发送会收到忙碌提示，历史记录里不会多出被拒绝的发言，也不发布轮次完成事件。
- 取得执行权时尚不能暂停。只有进入 Agent 循环后才启用取消令牌，旧链路和模板追问不支持暂停。退出时按轮次 ID 释放，迟到的清理不会移除后继轮次。
- 防止跨用户误停他人会话；
- `POST /api/chat/pause` 只做一件事：**找到令牌并 `cancel()`**，把实际落库断点的工作交给正在执行的工作线程收口，天然避免两个请求并发写同一张断点表。

---

### 3.2 难点二：全轮次 3 个断点阶段 & 写工具不可逆红线

Agent 一轮工作分为三个核心阶段（对应 `CheckpointStage`）：

| 阶段编码 | 发生在何时 | 暂停后保存什么 | 恢复后从哪接力 |
|---|---|---|---|
| `before_llm` | 即将调用大模型思考前，或上一批工具刚跑完、还没再次问模型 | 当前轮次进度、已积累证据预算、历史工具调用与结果列表 | 跳过重复动作，带着已有工具结果继续问模型 |
| `tool_running` | 正在串行/批处理执行本轮模型的 `tool_calls` | **已完成的工具结果 + 剩余未执行的工具清单** | **未执行的只读工具先补跑完**（凑齐 `tool_call_id` 配对），再问模型；绝不破坏 OpenAI Tool Call 对话结构 |
| `streaming_output` | 终态输出已经吐出部分文字（`partialText`）时被暂停 | 已发给前端的前半段正文 + 本轮证据与引用注号 | 给模型下发“延续指令”，接上前半段继续输出，并在尾部做重叠裁剪 |

#### 关键红线：为什么“未执行的代挂直接拦，已提交的代挂绝不退”？

```mermaid
flowchart TD
    P["工具循环内收到暂停信号 CancelToken.isCancelled()"] --> CheckTool{"当前待执行/刚执行完的工具类型"}
    CheckTool -- "只读工具未执行 (rag_search / recent_visits)" --> SkipRead["跳过并记入未完成列表，保存断点 TOOL_RUNNING"]
    CheckTool -- "写工具 register_dept 尚未执行" --> BlockWrite["立即拦截！不触碰数据库，也不算已挂号"]
    CheckTool -- "register_dept 已经提交到 MySQL 事务" --> CommitLock["触发已提交副作用锁 committedBooking"]
    CommitLock --> RefusePause["拒绝暂停！调用 finishCommittedWrapUp 返回确定性挂号确认与硬警报原文"]
```

- **动手前拦截**：代挂 `register_dept` 是修改业务事实的写操作。既然患者已经在排队执行它之前按下了暂停，系统**绝不能帮他挂上号再告诉他“我暂停了”**。直接拦截最符合直觉，断点恢复后模型会根据上下文重新决定是否需要代挂。
- **动手后绝不撤回**：反过来，一旦 `register_dept` 的单库 ACID 事务已经提交成功（号已经挂上、会话已经关闭、`committedBooking` 已置位），此时**绝不允许再走暂停或降级旧链路**——系统会忽略取消信号，强制走确定性收尾文案，把挂号成功科室与档案硬警报原文交到患者手里。之后患者若真想换科室，走业务层的**单次自主改科**（`PUT /api/chat/register`）即可。

---

### 3.3 难点三：断点状态机、去唯一键与并发防卡死

#### 状态机流转

```mermaid
stateDiagram-v2
    [*] --> paused: 患者主动暂停并落库成功
    paused --> resuming: 点继续 / 发纯继续短语（SQL CAS 抢占）
    paused --> discarded: 患者改发新症状/新问题（放弃旧断点）

    resuming --> paused: 恢复中途异常由 finally 回退
    resuming --> completed: 续诊顺利交付最终结论
    resuming --> discarded: 续诊期间再度被暂停（旧断点作废并另存新 paused）或新建断点覆盖清理

    completed --> [*]
    discarded --> [*]
```

#### 两个容易踩坑的数据库与并发细节

1. **为什么 `chat_checkpoint` 不给 `session_id` 建物理唯一索引？**
   这张表带了逻辑删除字段 `deleted`。如果在 `(session_id)` 上建唯一索引，老断点逻辑删除后再建新断点就会直接触发唯一键冲突。
   因此系统采用：**`(session_id, status)` 复合普通索引 + 写新断点前先执行批量作废 `discardActiveBySession`** + **状态流转全部走 SQL 条件更新（CAS）**。

2. **怎么保证高并发双击不重复生成，崩溃又不死锁？**

```java
// backend/chat/src/main/java/com/guide/chat/mapper/ChatCheckpointMapper.java
@Update("UPDATE chat_checkpoint SET status = #{toStatus}, updated_at = NOW() "
        + "WHERE id = #{id} AND session_id = #{sessionId} AND status = #{fromStatus} AND deleted = 0")
int tryTransitionStatus(@Param("id") String id,
                        @Param("sessionId") String sessionId,
                        @Param("fromStatus") String fromStatus,
                        @Param("toStatus") String toStatus);
```

配合 `ChatService.executeResume` 的“**先抢占，失败必回退**”护栏：

```java
// backend/chat/src/main/java/com/guide/chat/service/ChatService.java
private boolean executeResume(String userId, ChatSession session, ChatCheckpoint checkpoint, SseEmitter emitter) {
    String sessionId = session.getId();
    // 1. 谁抢到 paused -> resuming 这 1 行，谁才能继续；手快双击的第二个请求直接抛 CHECKPOINT_CONFLICT
    if (!checkpointService.tryClaimForResume(checkpoint.getId(), sessionId)) {
        throw new BizException(ErrorCode.CHECKPOINT_CONFLICT);
    }
    boolean settled = false;
    try {
        boolean completed = agentLoopService.resume(userId, session, checkpoint, emitter)
                != AgentLoopService.TurnOutcome.PAUSED;
        settled = true;
        return completed;
    } finally {
        // 2. 只要没正常收尾（例如抛运行时异常），立刻把 resuming 退回 paused，防止断点永久卡死
        if (!settled) {
            checkpointService.releaseResumingToPaused(checkpoint.getId(), sessionId);
        }
    }
}
```

3. **先摘牌，再发 `paused`**：
   服务端保存完断点后，会**先调用 `activeTurnRegistry.unregister(...)` 把本轮从活跃表里摘掉**，再向前端推送 SSE `paused` 事件。否则手速快的患者在看到「继续回答」按钮的同一毫秒点下去，旧线程可能还没走出 `finally`，新请求就会撞上 `CHAT_TURN_BUSY(3003)` 报错。

---

### 3.4 难点四：无感恢复的四大工程细节

要让“恢复出来的结果跟没暂停过一样自然”，光把状态存进数据库还不够，必须处理好四个细节：

1. **精准分流“纯继续”与“新问题”**：
   - 点击「继续回答」时，前端将 `paused` 事件中的 `checkpointId` 作为 `resumeCheckpointId` 提交。直接输入「继续」「继续说」「接着查」等 15 个纯继续短语之一（`CheckpointService.PURE_RESUME_PHRASES`）时，后端会查找该会话最新的 `paused` 断点。
   - 关键在于：**恢复路径绕过 `SufficiencyRule`（追问前置拦截），且不把“继续”当成真实患者症状写进聊天记录**，避免历史记录里多出无意义的“继续”气泡，同时一旦患者发了包含新症状的句子（哪怕写了“继续，我还有点胸闷”），立刻按新消息处理并将旧断点置为 `discarded`。

2. **工具中途暂停的配对补跑**：
   大模型一次可能同时下发多个 `tool_calls`（例如同时查 2 个关键词）。如果第一个执行完、第二个还没来得及跑就被暂停了，直接把半套工具响应发回给模型会报协议校验错误（每个 `tool_call_id` 必须有对应 `tool` 结果）。
   恢复时，`AgentLoopService` 会先把上次没跑完的**剩余工具清单顺序补齐**（再遇到取消就再暂停），完整凑齐这一批工具响应后再进入下一轮模型决策。

3. **保住前缀缓存 + 输出重叠裁剪（`OverlapTrimmer`）**：
   系统提示词里包含静态前缀（对 DeepSeek 等模型开启前缀缓存可大幅降低首字延迟与成本）。因此断点续写指令（`buildContinuationInstruction`）**绝不改动静态 System 模板**，而是作为动态上下文注入：告诉模型“之前已输出到某段，请无缝续写”。如果模型偶尔多客气了一句把前文末尾又重复了一遍，后端通过 `OverlapTrimmer`（`overlapLength` / `trimOverlapOnly` / `mergeReplies`）把首尾重合片段裁掉后再拼接落库。

4. **墙钟重置与证据预算还原**：
   - **暂停不算耗时**：如果患者暂停去倒了杯水、3 分钟后再点继续，直接用初始 `startTime` 会瞬间触发 20 秒软超时 / 30 秒硬超时。因此系统把 `accumulatedActiveMs`（已消耗活跃毫秒数）存进断点，恢复时**重新记录本段起跑时间**，总耗时的预算统计精准扣除中间等待时间。
   - **证据预算分开计算**。主证据默认上限为 5,000 Token，父块背景另有 8,000 Token。恢复时从断点快照还原已检索片段、引用编号和检索尝试次数，继续执行 `mustRetrieve` 校验。

5. **[个人资料与 Token 活动](architecture/链路A-导诊对话.md#个人资料与-token-活动)**按实际响应计量。暂停时保存本段已采集的模型用量。若流被中断且未收到 `usage`，该次用量保留为空。恢复沿用原患者消息 ID，只追加恢复后新调用的用量，不把断点中的累计值或证据预算重复入账。个人资料中的最长对话用时取会话创建至最后一条消息的时间差，可能包含暂停等待时间，与超时控制使用的 `accumulatedActiveMs` 分开计算。

---

## 4. 患者端配合与边界清单

### 4.1 患者端体验配合

- **暂停回答**。流式回答期间，输入框的发送按钮切换为暂停。已有会话编号时，前端请求暂停并等待 `paused` 事件。若服务端返回 `paused=false`，当前回答继续。等待超时或连接异常时，通过会话详情核对断点和挂号结果。尚未取得会话编号时，前端直接取消本次请求并清理空占位。
- **弱网误触与静默对账**：如果遇到真实断连但服务端其实刚刚完成代挂闭环，前端会静默拉取会话详情并对账真实状态，原地收敛为已挂号只读态；暂停态更新也按同一 `checkpointId` 原地刷新气泡，不会重复长出新气泡。
- **跨刷新恢复**：重新进入带未完结断点的历史会话时，通过会话详情返回当前活跃断点，患者在对话流末尾即可看到温和的续诊提示与入口，一键唤醒 `paused` 断点。

### 4.2 已知能力边界与配置开关

| 维度 | 当前设计边界说明 |
|---|---|
| **部署模式** | `ActiveTurnRegistry` 基于单机内存实现；本项目为单实例 Spring Boot 架构，暂不跨多实例广播取消信号（已落库的断点本身支持跨重启恢复）。 |
| **开关兼容** | Checkpoint 依赖 Agent 多步循环状态；当 `agent.enabled=false` 回退到传统线性旧链路时，不启用暂停断点功能。 |
| **挂号互斥** | 会话一旦通过手动挂号或代挂（`register_dept`）完成并关闭，历史导诊记录进入只读态，换科需求统一走自主改科（`PUT /api/chat/register`）；若本轮已提交代挂（`committedBooking` 生效），则会拒绝暂停信号，确保挂号结果与硬警报完整交付。 |
