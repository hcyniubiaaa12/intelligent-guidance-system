import http from './http'

// 患者端导诊接口（链路 A + 链路 C 前半）
// 对话走 SSE，不在本文件：见 src/utils/sse.js（EventSource 带不了 Bearer 头与请求体）

/** 挂号页科室列表（仅启用科室）：resolve = [{ id, name, location, intro }] */
export function listDepts() {
  return http.get('/chat/depts')
}

/**
 * 一条结论卡的挂号状态（挂号页加载时按 recordId 查一次）。
 * resolve = { booked, actualDeptId, actualDept, actualDeptLocation,
 *             registerSource, modifiable, recDeptId, recTop3, sessionId }；
 * 未挂号走首次确认；代挂且 modifiable=true 可修改 1 次；已锁定直接渲染只读成功态
 */
export function getRegisterStatus(recordId) {
  return http.get('/chat/register-status', { params: { recordId } })
}

/**
 * 挂号确认：写 actual_dept / register_source=manual / 命中标记 / 会话置 closed。
 * resolve = { sessionId, deptId, deptName, location, registerSource, modifiable }
 */
export function confirmRegister(data) {
  return http.post('/chat/register', data)
}

/**
 * 代挂记录单次自主改科：仅 register_source=agent 可修改 1 次，改后锁定为 agent_modified。
 * resolve = { sessionId, deptId, deptName, location, registerSource, modifiable }
 */
export function modifyRegister(data) {
  return http.put('/chat/register', data)
}

/**
 * 当前发言限制（页面加载 / 窗口聚焦时查一次）。
 * resolve = { muted, muteUntil, remainingSeconds, message }；未禁言时 remainingSeconds=0、message=null
 */
export function getRestriction() {
  return http.get('/chat/restriction')
}

/**
 * 主动暂停当前正在运行或流式输出的导诊轮次；由服务端落库暂停断点并经 SSE 通知。
 */
export function pauseTurn(sessionId) {
  return http.post('/chat/pause', { sessionId })
}
