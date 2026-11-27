package com.example.marketing.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.ErrorCode;
import com.example.marketing.common.json.MarketingJacksonModule;
import com.example.marketing.common.trace.TraceIds;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .registerModule(new MarketingJacksonModule());
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setValidator(validator)
                .build();
        MDC.put(TraceIds.MDC_TRACE_ID, "trace-123");
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void successIsWrappedWithTraceIdAndLongAsString() throws Exception {
        mockMvc.perform(get("/items/1855000000000000001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("OK"))
                .andExpect(jsonPath("$.data.id").value("1855000000000000001"))
                .andExpect(jsonPath("$.traceId").value("trace-123"))
                .andExpect(jsonPath("$.success").doesNotExist());
    }

    @Test
    void bizExceptionUsesErrorCodeAndHttpStatus() throws Exception {
        mockMvc.perform(get("/items/0"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(19999))
                .andExpect(jsonPath("$.message").value("Item 0 is sold out"))
                .andExpect(jsonPath("$.traceId").value("trace-123"));
    }

    @Test
    void bodyValidationErrorsListFields() throws Exception {
        mockMvc.perform(post("/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"quantity\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(CommonErrorCode.BAD_REQUEST.code()))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.field == 'name')]").exists())
                .andExpect(jsonPath("$.data[?(@.field == 'quantity')]").exists());
    }

    @Test
    void malformedJsonIsBadRequest() throws Exception {
        mockMvc.perform(post("/items").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(CommonErrorCode.BAD_REQUEST.code()))
                .andExpect(jsonPath("$.message").value("Malformed request body"));
    }

    @Test
    void missingHeaderIsBadRequest() throws Exception {
        mockMvc.perform(post("/items/1/claim"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(CommonErrorCode.BAD_REQUEST.code()));
    }

    @Test
    void unsupportedMethodIs405() throws Exception {
        mockMvc.perform(delete("/items/1"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value(CommonErrorCode.METHOD_NOT_ALLOWED.code()));
    }

    @Test
    void unexpectedExceptionIsMaskedAs500() throws Exception {
        mockMvc.perform(get("/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(CommonErrorCode.INTERNAL_ERROR.code()))
                .andExpect(jsonPath("$.message").value(CommonErrorCode.INTERNAL_ERROR.defaultMessage()));
    }

    enum TestErrorCode implements ErrorCode {
        SOLD_OUT;

        @Override
        public int code() {
            return 19999;
        }

        @Override
        public String defaultMessage() {
            return "Sold out";
        }

        @Override
        public int httpStatus() {
            return 409;
        }
    }

    record Item(Long id, String name) {
    }

    record CreateItemRequest(@NotBlank String name, @Min(1) int quantity) {
    }

    @RestController
    static class TestController {

        @GetMapping("/items/{id}")
        ApiResponse<Item> get(@PathVariable long id) {
            if (id == 0) {
                throw new BizException(TestErrorCode.SOLD_OUT, "Item 0 is sold out");
            }
            return ApiResponse.ok(new Item(id, "coupon"));
        }

        @PostMapping("/items")
        ApiResponse<List<String>> create(@Valid @RequestBody CreateItemRequest request) {
            return ApiResponse.ok(List.of(request.name()));
        }

        @PostMapping("/items/{id}/claim")
        ApiResponse<Void> claim(@PathVariable long id, @RequestHeader("Idempotency-Key") String key) {
            return ApiResponse.ok();
        }

        @GetMapping("/boom")
        ApiResponse<Void> boom() {
            throw new IllegalStateException("secret internal detail");
        }
    }
}
