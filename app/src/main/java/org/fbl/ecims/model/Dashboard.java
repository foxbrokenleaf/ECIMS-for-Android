package org.fbl.ecims.model;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/** 个人中心概览：{@code GET /api/v1/dashboard/}。 */
public class Dashboard {

    @SerializedName("user_count")
    public int userCount;

    @SerializedName("managed_users")
    public List<User> managedUsers;

    public List<User> managedUsersOrEmpty() {
        return managedUsers == null ? new ArrayList<>() : managedUsers;
    }
}
