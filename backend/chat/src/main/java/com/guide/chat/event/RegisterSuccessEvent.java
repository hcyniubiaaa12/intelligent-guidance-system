package com.guide.chat.event;

/**
 * 挂号成功事件（链路 C 触点 {@code register_success} 的解耦桥）：
 * {@code chat} 模块在挂号事务提交逻辑内发布本事件、不反向依赖 {@code feedback} 模块
 * （依赖方向保持单向 {@code feedback → chat}）；由 {@code feedback} 侧经
 * {@code @TransactionalEventListener(AFTER_COMMIT)} 在事务提交后旁路补记埋点。
 */
public record RegisterSuccessEvent(String recordId, String userId, String deptId) {
}
