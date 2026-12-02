package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** 登录响应。token 只返回一次，数据库只存 SHA-256。 */
public class LoginResult {

    public String token;

    @SerializedName("token_type")
    public String tokenType;

    @SerializedName("expires_at")
    public String expiresAt;

    public User user;
}
