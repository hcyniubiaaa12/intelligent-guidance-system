# 链路 D：鉴权链路

> 本文是《总体架构与链路设计.md》（仓库根，**总册**）的分册之一。全局约定——分层视图与设计原则、模块职责边界与依赖方向、部署形态、已定参数汇总——都在总册；动本册前先读总册 §1 / §3 / §5。

### 链路 D：鉴权链路

```
患者/管理员 → 登录(POST /api/auth/login) → JWT 签发(含角色)
    → 前端存储(Axios 拦截器携带 Authorization)
    → JwtAuthFilter 校验 → SecurityContext 注入
    → 接口鉴权：/api/admin/** 仅 ROLE_ADMIN；/api/chat/**、/api/guide/** 仅登录
```

- `/api/auth/register` 默认创建患者并签发登录凭证。性别和出生日期可选填，出生日期按 `birthYear`、`birthMonth`、`birthDay` 分段提交。资料全部留空时不建档，填写时在注册事务中写入 `user_health_profile`，非法值会使整笔注册回滚。管理员账号由初始化脚本或管理端创建。
- 注册字段约束见 [AuthDTO.Register](../../backend/auth/src/main/java/com/guide/auth/dto/AuthDTO.java)，前端边界检查见[登录表单自检](../../frontend/scripts/check-login-form.mjs)。字段校验失败返回业务码 `1001`。用户名预查冲突或写入时命中用户名唯一键返回 `2002`。
- `status=banned` 拒绝登录。禁言期间可以登录和查看记录，发言限制由链路 A 的入口校验执行。无权限访问受限接口时返回 403，前端展示提示并保留登录态。

### 游客访问：前端放开，后端不放宽

未登录可访问首页 `/`（含 `/#symptoms`、`/#guide`、`/#clinic`）、院区详情 `/clinic`、科室导航 `/departments` 和对话 `/chat`（路由 `meta.public`）。游客浏览使用示意目录，登录后才读取已启用科室。导诊请求与就诊记录仍要求登录。

- 游客进入对话页时不请求个人接口，可以点选部位、填写感受、选择时长或补充文字。选定部位并填写内容后，点击发送或按回车会在原对话打开登录弹窗，也可从会话抽屉或站点菜单登录。登录成功后由患者确认发送，不自动提交主诉。取消或以患者身份登录都会保留部位、声明句、感受、时长和自填内容，登录成功再加载就诊记录和问诊限制。草稿只在当前页面内存里，刷新或退出登录后清空。
- 直接访问 `/login`、进入受保护页面或登录过期时，在重新挂载的对话页打开同一个弹窗，避免沿用过期会话。关闭弹窗返回首页，若游客有待编辑草稿则返回对话。成功后由 `loginDestination` 按角色恢复站内目标，患者默认到 `/`，管理员默认到 `/admin/dashboard`。
- `/records`（就诊记录）和 `/register`（确认挂号或修改科室）需要登录。`/admin/**` 还需管理员权限。`/preview` 允许公开访问。
- 个人记录、档案和导诊接口均要求登录。就诊记录从对话页的「历史」抽屉进入。游客可点「查看全部记录」前往 `/records`，登录前不加载个人内容。登录后区分记录为空和加载失败，加载失败时提供重试入口。

### 登录过期与登出

JSON 请求和 SSE 共用 [onUnauthorized](../../frontend/src/utils/authRedirect.js) 处理 401 或业务码 `2000`。调用方仍需向页面传递请求失败或流错误。

- 公开路由上的游客保留当前页面和草稿。已有登录凭证失效或当前路由受保护时，清理用户与会话状态，跳转至 `/login` 并携带原站内地址。已经在 `/login` 时不重复跳转。
- 主动登出时先携带凭证调用 `POST /api/auth/logout`，服务端据此删除 Redis 登录态。请求使用 `skipAuthRedirect`，无论接口是否成功都在 `finally` 清理本地状态，回到游客首页。

路由、登录状态和重定向组合由[患者端界面检查](../../frontend/scripts/check-patient-ui.mjs)覆盖，草稿生命周期见[游客草稿检查](../../frontend/scripts/check-guest-draft.mjs)。

---
