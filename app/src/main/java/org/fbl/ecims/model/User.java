package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

/** 当前用户，对应 {@code /api/v1/auth/me/}。 */
public class User {

    public long id;
    public String username;
    public String email;

    @SerializedName("is_staff")
    public boolean staff;

    @SerializedName("is_superuser")
    public boolean superuser;

    @SerializedName("is_active")
    public boolean active = true;

    @SerializedName("date_joined")
    public String dateJoined;

    @SerializedName("last_login")
    public String lastLogin;

    public String roleLabel() {
        if (superuser) {
            return "超级用户";
        }
        return staff ? "员工" : "普通用户";
    }
}
