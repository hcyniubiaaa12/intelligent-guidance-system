package com.guide.admin.controller;

import com.guide.auth.security.LoginUser;
import com.guide.auth.security.LoginUserHolder;
import com.guide.chat.dto.ChatDTO;
import com.guide.chat.dto.RecordDTO;
import com.guide.chat.service.ChatService;
import com.guide.chat.service.RecordService;
import com.guide.common.api.ErrorCode;
import com.guide.common.api.Result;
import com.guide.common.exception.BizException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 患者端导诊接口（链路 A + 链路 C 前半）。
 * 对话走 SSE（POST + Bearer 头，前端用 fetch 流式读取——EventSource 无法带请求头与请求体）；
 * 挂号确认 = register_success 触点的事实来源：写 actual_dept 后由事务提交事件异步/旁路补埋点。
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;
    private final RecordService recordService;

    /** 发送消息并建立 SSE 流（delta / question / result / done / error / paused） */
    @PostMapping(value = "/message", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter message(@Valid @RequestBody ChatDTO.MessageReq request) {
        return chatService.stream(currentUserId(), request);
    }

    /** 患者主动暂停当前正在执行的导诊轮次并保存断点 */
    @PostMapping("/pause")
    public Result<ChatDTO.PauseVO> pause(@Valid @RequestBody ChatDTO.PauseReq request) {
        return Result.ok(new ChatDTO.PauseVO(chatService.pause(currentUserId(), request.sessionId())));
    }

    /** 当前发言限制（页面加载 / 窗口聚焦时查一次，用于输入区禁用态与倒计时） */
    @GetMapping("/restriction")
    public Result<ChatDTO.RestrictionVO> restriction() {
        return Result.ok(chatService.restriction(currentUserId()));
    }

    /** 挂号页科室列表（仅启用科室） */
    @GetMapping("/depts")
    public Result<List<ChatDTO.DeptVO>> depts() {
        return Result.ok(chatService.listDepts());
    }

    /** 挂号确认：写 actual_dept、register_source 与命中标记、会话置 closed，提交后经事件旁路补埋点 */
    @PostMapping("/register")
    public Result<ChatDTO.RegisterVO> register(@Valid @RequestBody ChatDTO.RegisterReq request) {
        return Result.ok(chatService.confirmRegister(currentUserId(), request));
    }

    /** 代挂记录自主改科：仅 register_source=agent 可在任意时间修改 1 次，改后锁定为 agent_modified */
    @PutMapping("/register")
    public Result<ChatDTO.RegisterVO> modifyRegister(@Valid @RequestBody ChatDTO.RegisterReq request) {
        return Result.ok(chatService.modifyRegister(currentUserId(), request));
    }

    /**
     * 一条结论卡的挂号状态（患者端挂号页加载时查一次）。
     * 已挂号 ⇒ 页面直接渲染成功态，不再出现可点的「确认挂号」（工单 04 规则 6）。
     */
    @GetMapping("/register-status")
    public Result<RecordDTO.RegisterStatusVO> registerStatus(@RequestParam String recordId) {
        if (recordId.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "缺少导诊记录");
        }
        return Result.ok(recordService.registerStatus(currentUserId(), recordId));
    }

    private String currentUserId() {
        return LoginUserHolder.current()
                .map(LoginUser::userId)
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED));
    }
}
