package com.example.marketing.mock.channel;

import com.example.marketing.api.channel.ChannelSendRequest;
import com.example.marketing.api.channel.ChannelSendResponse;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The provider API reach-service calls (docs/design/03-api.md section 5). The HTTP status is the provider
 * answer: 200 accepted, 400 not retryable, 429 throttled, 503 simulated failure.
 */
@Tag(name = "Internal: channel providers")
@RestController
@RequestMapping("/internal/v1/channels")
public class InternalChannelController {

    private final ChannelService channels;

    public InternalChannelController(ChannelService channels) {
        this.channels = channels;
    }

    @Operation(summary = "Send one message", description = "Idempotent by messageId.")
    @PostMapping("/{channel}/send")
    public ResponseEntity<ApiResponse<ChannelSendResponse>> send(@PathVariable String channel,
                                                                @RequestBody ChannelSendRequest request) {
        if (!ChannelService.CHANNELS.contains(channel)) {
            return ResponseEntity.status(400).body(ApiResponse.error(CommonErrorCode.BAD_REQUEST,
                    "unknown channel " + channel, null));
        }
        ChannelService.Result result = channels.send(channel, request);
        if (result.status() == 200) {
            return ResponseEntity.ok(ApiResponse.ok(new ChannelSendResponse(result.providerMsgId())));
        }
        ErrorCode code = switch (result.status()) {
            case 400 -> CommonErrorCode.BAD_REQUEST;
            case 429 -> CommonErrorCode.TOO_MANY_REQUESTS;
            default -> CommonErrorCode.DEPENDENCY_UNAVAILABLE;
        };
        return ResponseEntity.status(result.status()).body(ApiResponse.error(code, result.reason(), null));
    }
}
