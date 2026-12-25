package org.fbl.ecims.ui;

/** 助手界面里的一条消息（含待回复 / 失败状态）。 */
public class ChatMessage {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";

    public String role;
    public String content;
    public boolean pending;
    public boolean error;

    public ChatMessage(String role, String content) {
        this.role = role;
        this.content = content;
    }

    public ChatMessage(String role, String content, boolean pending, boolean error) {
        this.role = role;
        this.content = content;
        this.pending = pending;
        this.error = error;
    }
}
