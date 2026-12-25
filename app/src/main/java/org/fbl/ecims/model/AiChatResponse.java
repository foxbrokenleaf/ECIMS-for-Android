package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** POST /api/v1/ai/chat/ 的成功响应。 */
public class AiChatResponse {

    public String answer;
    public String model;
    public Usage usage;

    public static class Usage {
        @SerializedName("prompt_tokens")
        public Integer promptTokens;

        @SerializedName("completion_tokens")
        public Integer completionTokens;
    }
}
