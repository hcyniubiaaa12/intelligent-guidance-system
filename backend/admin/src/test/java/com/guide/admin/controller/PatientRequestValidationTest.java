package com.guide.admin.controller;

import com.guide.auth.service.AuthService;
import com.guide.chat.service.ChatService;
import com.guide.chat.service.RecordService;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 经过真实 Spring MVC 参数绑定、校验和异常处理，非法输入不能进入业务服务。 */
class PatientRequestValidationTest {
    private final AuthService auth = mock(AuthService.class);
    private final ChatService chat = mock(ChatService.class);
    private final RecordService records = mock(RecordService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(auth), new ChatController(chat, records))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void noSideEffects() {
        verifyNoInteractions(auth, chat, records);
    }

    @Test
    void missingRegisterStatusIdIsNotAServerError() throws Exception {
        invalid(get("/api/chat/register-status"), "缺少必要参数");
    }

    @Test
    void blankRegisterStatusIdIsRejectedBeforeLookup() throws Exception {
        invalid(get("/api/chat/register-status").param("recordId", "   "), "缺少导诊记录");
    }

    @Test
    void badBirthDateDoesNotLeakJacksonErrorsOrRawInput() throws Exception {
        invalid(post("/api/auth/register").contentType(APPLICATION_JSON)
                .content("""
                        {"birthYear":"not-a-year"}
                        """), "请检查填写的内容和格式");
    }

    @Test
    void blankDepartmentHasAHumanReadableMessage() throws Exception {
        invalid(post("/api/chat/register").contentType(APPLICATION_JSON)
                .content("""
                        {"recordId":"1","deptId":" "}
                        """), "请选择科室");
    }

    @Test
    void invalidStreamReturnsReadableJsonBeforeSseStarts() throws Exception {
        invalid(post("/api/chat/message").accept(TEXT_EVENT_STREAM, APPLICATION_JSON)
                .contentType(APPLICATION_JSON).content("{}"), "请输入症状描述");
    }

    @Test
    void oversizedNicknameIsRejectedBeforeInsert() throws Exception {
        invalid(post("/api/auth/register").contentType(APPLICATION_JSON)
                .content("""
                        {"username":"tester","password":"example","nickname":"%s"}
                        """.formatted("名".repeat(65))), "昵称不能超过 64 个字符");
    }

    @Test
    void singleCharUsernameIsRejectedBeforeInsert() throws Exception {
        invalid(post("/api/auth/register").contentType(APPLICATION_JSON)
                .content("""
                        {"username":"a","password":"example"}
                        """), "用户名长度需在 2-32 位之间");
    }

    @Test
    void twoCharUsernamePassesValidation() throws Exception {
        AuthService localAuth = mock(AuthService.class);
        MockMvc localMvc = MockMvcBuilders.standaloneSetup(new AuthController(localAuth))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        localMvc.perform(post("/api/auth/register").contentType(APPLICATION_JSON)
                        .content("""
                                {"username":"陈增","password":"example"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    private void invalid(MockHttpServletRequestBuilder request, String message) throws Exception {
        mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAM_INVALID.getCode()))
                .andExpect(jsonPath("$.message").value(message));
    }
}
