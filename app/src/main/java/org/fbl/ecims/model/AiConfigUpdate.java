package org.fbl.ecims.model;

import com.google.gson.JsonObject;

/** 修改 AI 配置（POST/PUT/PATCH /api/v1/ai/config/）。 */
public class AiConfigUpdate {

    public String apiBaseUrl;
    public String apiKey;
    public String model;
    public boolean active = true;
    public double temperature = 0.3;
    public int maxTokens = 800;
    public int timeout = 30;
    public boolean clearKey;

    public JsonObject toJson() {
        JsonObject body = new JsonObject();
        if (apiBaseUrl != null) {
            body.addProperty("api_base_url", apiBaseUrl.trim());
        }
        if (model != null) {
            body.addProperty("model", model.trim());
        }
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            body.addProperty("api_key", apiKey.trim());
        }
        if (clearKey) {
            body.addProperty("clear_key", true);
        }
        body.addProperty("is_active", active);
        body.addProperty("temperature", temperature);
        body.addProperty("max_tokens", maxTokens);
        body.addProperty("timeout", timeout);
        return body;
    }

    public static AiConfigUpdate from(AiConfig config) {
        AiConfigUpdate update = new AiConfigUpdate();
        if (config != null) {
            update.apiBaseUrl = config.apiBaseUrl;
            update.model = config.model;
            update.active = config.active;
            update.temperature = config.temperature;
            update.maxTokens = config.maxTokens > 0 ? config.maxTokens : 800;
            update.timeout = config.timeout > 0 ? config.timeout : 30;
        }
        return update;
    }
}
