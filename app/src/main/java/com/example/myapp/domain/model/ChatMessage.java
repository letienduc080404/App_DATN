package com.example.myapp.domain.model;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Model chứa nội dung tin nhắn chat với ID ổn định duy nhất cho RecyclerView.
 */
public class ChatMessage {
    private static final AtomicLong NEXT_ID = new AtomicLong(1);

    private final long id;
    private final String text;
    private final boolean isFromUser;

    public ChatMessage(String text, boolean isFromUser) {
        this.id = NEXT_ID.getAndIncrement();
        this.text = text;
        this.isFromUser = isFromUser;
    }

    public long getId() {
        return id;
    }

    public String getText() {
        return text;
    }

    public boolean isFromUser() {
        return isFromUser;
    }
}
