package com.guide.auth.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.properties.JwtProperties;
import com.guide.auth.util.JwtUtil;
import com.guide.common.util.RedisUtil;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS;
import static org.springframework.http.HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD;
import static org.springframework.http.HttpHeaders.ORIGIN;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Vite 改写 Host 后，浏览器仍会携带页面 Origin。必须经过真实 Security 过滤器链。 */
@SpringJUnitWebConfig({SecurityConfig.class, SettingsCorsTest.TestConfig.class})
class SettingsCorsTest {
    private static final String CLIENT = "http://localhost:5173";
    private static final String SETTINGS = "http://localhost:8080/api/settings";
    private MockMvc mvc;

    @Configuration
    @EnableWebMvc
    static class TestConfig {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }

        @Bean JwtAuthFilter jwtAuthFilter() {
            return new JwtAuthFilter(mock(JwtUtil.class), mock(RedisUtil.class), new JwtProperties());
        }
    }

    @BeforeEach
    void setUp(WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @Test
    void acceptsSettingsPatchPreflightWithBearerAndJsonHeaders() throws Exception {
        mvc.perform(options(SETTINGS).header(ORIGIN, CLIENT)
                        .header(ACCESS_CONTROL_REQUEST_METHOD, "PATCH")
                        .header(ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(ACCESS_CONTROL_ALLOW_ORIGIN, CLIENT))
                .andExpect(header().string(ACCESS_CONTROL_ALLOW_METHODS, containsString("PATCH")));
    }

    @Test
    void actualPatchReachesAuthenticationAndStillRequiresLogin() throws Exception {
        mvc.perform(patch(SETTINGS).header(ORIGIN, CLIENT)
                        .contentType("application/json").content("{\"fontFamily\":\"serif\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(ACCESS_CONTROL_ALLOW_ORIGIN, CLIENT));
    }

    @Test
    void unrelatedEndpointsKeepTheirExistingMethods() throws Exception {
        mvc.perform(options("http://localhost:8080/api/profile").header(ORIGIN, CLIENT)
                        .header(ACCESS_CONTROL_REQUEST_METHOD, "PATCH"))
                .andExpect(status().isForbidden());
    }
}
