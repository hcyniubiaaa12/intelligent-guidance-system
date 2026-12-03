package com.guide.chat.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JsonStringFieldStreamerTest {

    @Test
    @DisplayName("按分片实时提取顶层 reply 字符串，支持转义字符与跨分片 \\uXXXX 解码")
    void streamsTopLevelReplyAcrossSplitChunksAndEscapes() {
        List<String> deltas = new ArrayList<>();
        JsonStringFieldStreamer streamer = new JsonStringFieldStreamer("reply", deltas::add);

        String json = "{\"reply\":\"建议先挂\\\"心血管内科\\\"。\\n原因：\\u6d3b动后胸闷\\\\休息缓解。\",\"dept\":\"心血管内科\"}";
        // 按 3 字符超细碎切分，确保所有跨分片转义（\"、\n、\u6d3b、\\）都被覆盖
        for (int i = 0; i < json.length(); i += 3) {
            streamer.accept(json.substring(i, Math.min(json.length(), i + 3)));
        }

        assertThat(deltas).isNotEmpty();
        assertThat(String.join("", deltas))
                .isEqualTo("建议先挂\"心血管内科\"。\n原因：活动后胸闷\\休息缓解。");
        assertThat(streamer.emitted()).isEqualTo(String.join("", deltas));
    }

    @Test
    @DisplayName("跳过嵌套对象与数组里的同名 reply 键，只提取顶层 reply")
    void ignoresNestedReplyKeysAndFindsTopLevelReplyEvenWhenNotFirst() {
        List<String> deltas = new ArrayList<>();
        JsonStringFieldStreamer streamer = new JsonStringFieldStreamer("reply", deltas::add);

        String json = "{\"meta\":{\"reply\":\"嵌套误导\"},\"items\":[{\"reply\":\"数组误导\"}],"
                + "\"confidence\":0.82,\"reply\":\"真正的顶层回复\"}";
        streamer.accept(json);

        assertThat(streamer.emitted()).isEqualTo("真正的顶层回复");
        assertThat(deltas).containsExactly("真正的顶层回复");
    }

    @Test
    @DisplayName("无 reply 字段时不推送任何 delta")
    void emitsNothingWhenTargetFieldMissing() {
        List<String> deltas = new ArrayList<>();
        JsonStringFieldStreamer streamer = new JsonStringFieldStreamer("reply", deltas::add);

        streamer.accept("{\"dept\":\"骨科\",\"confidence\":0.7}");

        assertThat(deltas).isEmpty();
        assertThat(streamer.hasEmitted()).isFalse();
    }
}
