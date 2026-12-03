package com.example.myapp.ui.fragments;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.myapp.databinding.ItemChatAiBinding;
import com.example.myapp.databinding.ItemChatUserBinding;
import com.example.myapp.domain.model.ChatMessage;
import com.example.myapp.ui.viewmodel.ChatViewModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Adapter hiển thị hội thoại AI với stable IDs và DiffUtil theo ID duy nhất của từng ChatMessage.
 */
public class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnAiMessageClickListener {
        void onAiMessageClick(ChatMessage message);
    }

    private static final int VIEW_TYPE_USER = 1;
    private static final int VIEW_TYPE_AI = 2;

    private List<ChatMessage> messages = new ArrayList<>();
    private OnAiMessageClickListener aiMessageClickListener;

    public ChatAdapter() {
        setHasStableIds(true);
    }

    public ChatAdapter(OnAiMessageClickListener aiMessageClickListener) {
        this();
        this.aiMessageClickListener = aiMessageClickListener;
    }

    public void setMessages(List<ChatMessage> newMessages) {
        List<ChatMessage> updated = newMessages != null ? new ArrayList<>(newMessages) : new ArrayList<>();
        DiffUtil.DiffResult result = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return messages.size(); }
            @Override public int getNewListSize() { return updated.size(); }

            @Override
            public boolean areItemsTheSame(int oldPos, int newPos) {
                return messages.get(oldPos).getId() == updated.get(newPos).getId();
            }

            @Override
            public boolean areContentsTheSame(int oldPos, int newPos) {
                ChatMessage oldMsg = messages.get(oldPos);
                ChatMessage newMsg = updated.get(newPos);
                return oldMsg.isFromUser() == newMsg.isFromUser()
                        && Objects.equals(oldMsg.getText(), newMsg.getText());
            }
        });

        this.messages = updated;
        result.dispatchUpdatesTo(this);
    }

    @Override
    public int getItemViewType(int position) {
        return messages.get(position).isFromUser() ? VIEW_TYPE_USER : VIEW_TYPE_AI;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == VIEW_TYPE_USER) {
            ItemChatUserBinding b = ItemChatUserBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new UserViewHolder(b);
        } else {
            ItemChatAiBinding b = ItemChatAiBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new AiViewHolder(b);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        ChatMessage message = messages.get(position);
        if (holder instanceof UserViewHolder) {
            ((UserViewHolder) holder).bind(message);
        } else if (holder instanceof AiViewHolder) {
            ((AiViewHolder) holder).bind(message, aiMessageClickListener);
        }
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    @Override
    public long getItemId(int position) {
        return messages.get(position).getId();
    }

    static class UserViewHolder extends RecyclerView.ViewHolder {
        private final ItemChatUserBinding binding;

        UserViewHolder(ItemChatUserBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ChatMessage message) {
            binding.tvMessage.setText(message.getText());
        }
    }

    static class AiViewHolder extends RecyclerView.ViewHolder {
        private final ItemChatAiBinding binding;

        AiViewHolder(ItemChatAiBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ChatMessage message, OnAiMessageClickListener clickListener) {
            // Hiển thị “AI đang suy nghĩ...” khi là tin nhắn tạm chờ Gemini/RPC trả về
            if (ChatViewModel.isThinkingMarker(message.getText())) {
                binding.tvMessage.setText("… AI đang suy nghĩ");
                binding.tvMessage.setAlpha(0.6f);
                binding.layoutActionsAi.setVisibility(View.GONE);
                binding.btnSpeakAi.setOnClickListener(null);
                binding.btnCopyAi.setOnClickListener(null);
            } else {
                binding.tvMessage.setText(message.getText());
                binding.tvMessage.setAlpha(1.0f);
                binding.layoutActionsAi.setVisibility(View.VISIBLE);
                binding.btnSpeakAi.setOnClickListener(v -> {
                    if (clickListener != null) {
                        clickListener.onAiMessageClick(message);
                    }
                });
                binding.btnCopyAi.setOnClickListener(v -> copyMessageToClipboard(v.getContext(), message.getText()));
            }
        }

        private void copyMessageToClipboard(Context context, String text) {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("AgriGuard AI", text));
                Toast.makeText(context, "Đã sao chép nội dung tin nhắn", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
