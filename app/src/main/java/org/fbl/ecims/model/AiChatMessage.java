package org.fbl.ecims.model;

/** /api/v1/ai/chat/ 的 history 条目。 */
public class AiChatMessage {

    public String role;
    public String content;

    public AiChatMessage() {
    }

    public AiChatMessage(String role, String content) {
        this.role = role;
        this.content = content;
    }
}
