package com.example.marketing.mock.channel;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo controls of the simulated providers (docs/design/03-api.md section 5; local only through the gateway).
 */
@Tag(name = "Mock: channel providers")
@RestController
@RequestMapping("/mock/v1/channels")
public class MockChannelController {

    private final ChannelService channels;

    public MockChannelController(ChannelService channels) {
        this.channels = channels;
    }

    @GetMapping("/{channel}/config")
    public ApiResponse<ChannelConfig> config(@PathVariable String channel) {
        return ApiResponse.ok(channels.config(known(channel)));
    }

    @Operation(summary = "Change latency, failure rates, QPS limit and receipt delay")
    @PutMapping("/{channel}/config")
    public ApiResponse<ChannelConfig> update(@PathVariable String channel, @RequestBody ChannelConfig changes) {
        return ApiResponse.ok(channels.updateConfig(known(channel), changes));
    }

    @Operation(summary = "Messages the provider accepted, newest first (recipients masked)")
    @GetMapping("/{channel}/records")
    public ApiResponse<List<ChannelRecord>> records(@PathVariable String channel,
                                                    @RequestParam(required = false) Long messageId,
                                                    @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(channels.records(known(channel), messageId, limit));
    }

    private static String known(String channel) {
        if (!ChannelService.CHANNELS.contains(channel)) {
            throw new BizException(CommonErrorCode.NOT_FOUND, "unknown channel " + channel);
        }
        return channel;
    }
}
