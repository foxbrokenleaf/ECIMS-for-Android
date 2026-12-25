package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** 当前用户的 AI 配置（GET /api/v1/ai/config/），服务端不会返回 api_key 明文。 */
public class AiConfig {

    public boolean configured;

    @SerializedName("api_base_url")
    public String apiBaseUrl = "";

    public String model = "";

    @SerializedName("has_key")
    public boolean hasKey;

    @SerializedName("is_active")
    public boolean active = true;

    public double temperature = 0.3;

    @SerializedName("max_tokens")
    public int maxTokens = 800;

    public int timeout = 30;
}
