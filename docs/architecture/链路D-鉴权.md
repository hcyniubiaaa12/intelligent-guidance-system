# 链路 D：鉴权链路

> 本文是《总体架构与链路设计.md》（仓库根，**总册**）的分册之一。全局约定——分层视图与设计原则、模块职责边界与依赖方向、部署形态、已定参数汇总——都在总册；动本册前先读总册 §1 / §3 / §5。

### 链路 D：鉴权链路

```
患者/管理员 → 登录(POST /api/auth/login) → JWT 签发(含角色)
    → 前端存储(Axios 拦截器携带 Authorization)
    → JwtAuthFilter 校验 → SecurityContext 注入
    → /api/admin/** 要求 ROLE_ADMIN
    → /api/chat/**、/api/records/** 和 /api/profile 要求登录
```

- `/api/auth/register` 默认创建患者并签发登录凭证。性别和出生日期可选填，出生日期按 `birthYear`、`birthMonth`、`birthDay` 分段提交。资料全部留空时不建档，填写时在注册事务中写入 `user_health_profile`，非法值会使整笔注册回滚。管理员账号由初始化脚本或管理端创建。
- 注册字段约束见 [AuthDTO.Register](../../backend/auth/src/main/java/com/guide/auth/dto/AuthDTO.java)。字段校验失败返回业务码 `1001`。用户名预查冲突或写入时命中用户名唯一键返回 `2002`。
- 管理员封禁与解封只写 `user.status`，保留患者同时修改的记忆开关。`status=banned` 拒绝登录。禁言期间可以登录和查看记录，发言限制由链路 A 的入口校验执行。无权限访问受限接口时返回 403，前端展示提示并保留登录态。
- [个人资料查询](链路A-导诊对话.md#个人资料与-token-活动) `GET /api/records/activity` 与就诊记录共用登录校验。服务端只使用 `LoginUserHolder` 中的账号 ID，客户端传入 `userId` 不会改变查询对象。允许筛选的唯一参数是 `year`。患者端用登录响应的用户名、昵称显示账户菜单，登出时一并清除。年度数据只保留在当前弹窗内，不写入浏览器持久存储。

### 健康档案并发编辑

`GET /api/profile` 返回 `revision`，未建档为 0。`PUT /api/profile` 提交该版本，成功返回新的 `{ revision }`。已有档案缺少版本或版本落后时返回业务码 `2011`。旧页面保留草稿，可先记下修改，再点「撤销改动」读取最新版。冲突与重新读取时同步刷新待确认列表。每次打开和刷新独立发起请求，只采纳当前弹窗的最新响应，防止旧数据让已处理候选重新出现。

档案写入先锁用户，再读取并锁定包含逻辑删除记录的档案行。接受候选在同一事务中合并当前档案、更新候选并记审计。每次写档递增版本。恢复已逻辑删除的档案时，即使候选内容已经存在也递增一次，使删除前的表单失效。表单有草稿时，确认候选后须回读并核对合并后的基线，避免顺带覆盖其他页面的修改。

用药按名称、起止月份区分疗程，手术按名称、发生月份区分记录。同名不同月份均须保留。确认过敏候选时，合并后的用药、过敏和手术自由文本合计也须满足表单上限（默认 120 字）。超限整笔回滚，候选保持待确认，版本不变。

### 公开导航与功能页

- 公开路由包括首页 `/`、院区 `/clinic`、科室 `/departments` 和人体图预览 `/preview`。访客只能访问示意目录。未登录访问受保护的路由时转到统一登录入口 `/login`，兼容原 `/admin/login`。
- 患者登录后默认进入 `/chat`。首页选择只用于当前草稿，登录不会自动发起问诊。`/records` 兼容历史记录入口，`/register` 用于确认挂号和改科。
- 患者登录后访问公开页或管理端时，路由守卫将其引回导诊页。跨标签页切换账号或退出后，旧标签页清理会话并重新判断角色。未发送的草稿仅在当前页面内存中保留。
- 登录成功后以服务端返回的角色分流。[loginDestination](../../frontend/src/utils/loginForm.js) 只接受与当前角色相符的站内功能页。患者不能跳到管理页，管理员默认进入 `/admin/dashboard`，不带入首页选择。管理端深链接可恢复到对应功能页，管理接口继续由服务端验证角色。

### 登录过期与登出

JSON 请求和 SSE 共用 [onUnauthorized](../../frontend/src/utils/authRedirect.js) 处理 401 或业务码 `2000`。公开页的游客保留当前页面。请求使用的凭证与当前账号不同时，忽略旧请求的过期通知。登录过期时清理会话，转回统一登录页 `/login`，保留目标路径和查询参数，移除导览等临时浮层的锚点。

主动退出时先携带凭证调用 `POST /api/auth/logout`，服务端据此删除 Redis 登录态。请求使用 `skipAuthRedirect`，在 `finally` 清除本地身份。患者回到公开首页，管理员回到统一登录页 `/login`。

路由和登录由[表单检查](../../frontend/scripts/check-login-form.mjs)与[界面检查](../../frontend/scripts/check-patient-ui.mjs)覆盖，另有[草稿检查](../../frontend/scripts/check-guest-draft.mjs)和[浏览器回归](../../frontend/scripts/test-patient-guide.mjs)。

---
