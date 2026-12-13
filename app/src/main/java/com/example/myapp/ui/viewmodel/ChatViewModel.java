package com.example.myapp.ui.viewmodel;

import android.app.Application;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Transformations;

import com.example.myapp.BuildConfig;
import com.example.myapp.data.local.AppDatabase;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.ChatMessageEntity;
import com.example.myapp.data.remote.GeminiApiHelper;
import com.example.myapp.data.remote.SingleLiveEvent;
import com.example.myapp.data.repository.AgriRepositoryImpl;
import com.example.myapp.domain.model.ChatMessage;
import com.example.myapp.domain.repository.AgriRepository;
import com.example.myapp.domain.repository.DataCallback;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ChatViewModel — Điều phối hội thoại giữa Google Gemini AI, lệnh điều khiển RPC ThingsBoard
 * và lưu lịch sử hội thoại theo từng tài khoản trong Room.
 */
public class ChatViewModel extends AndroidViewModel {

    private static final String TAG = "ChatViewModel";
    private static final String GEMINI_ERROR_TAG = "GEMINI_ERROR";
    private static final String THINKING_MARKER_BASE = "__THINKING__";
    public static final String THINKING_MARKER_PREFIX = "__THINKING__:";
    public static final int MAX_MULTI_TURN_MESSAGES = 20;

    public static final String WELCOME_MESSAGE =
            "Xin chào! Tôi là trợ lý AI tư vấn kỹ thuật nông nghiệp.\n\n" +
            "Hiện bạn đang muốn tư vấn cho loại cây trồng nào?\n" +
            "• Chọn gợi ý bên dưới hoặc nhắn: [tên cây] + [giai đoạn/vấn đề]";

    public static final String SYSTEM_INSTRUCTION =
            "Bạn là trợ lý AI chuyên tư vấn kỹ thuật nông nghiệp. Luôn trả lời NGẮN GỌN, SÚC TÍCH, ĐI THẲNG VÀO TRỌNG TÂM.\n\n" +
            "Quy tắc độ dài & trình bày:\n" +
            "- Giới hạn 3–5 gạch đầu dòng ngắn gọn (khoảng 60–110 từ), câu đơn rõ ý.\n" +
            "- KHÔNG mở bài/kết bài rườm rà, KHÔNG lặp lại câu hỏi của người dùng.\n" +
            "- Khi cần hỏi thêm, chỉ hỏi tối đa 1–2 câu ngắn nhất.\n\n" +
            "Nguyên tắc chuyên môn bắt buộc:\n" +
            "Khi được hỏi số đo, ưu tiên đọc số và đơn vị trước khi hỏi về cây. Chỉ phần trước 'Câu hỏi:' của lượt cuối là dữ liệu trạm. " +
            "Lịch sử và số người dùng cung cấp không phải số đo hiện tại. Nếu thiếu, quá hạn hoặc chưa xác minh được, nói rõ chưa có số đo hiện tại, không dùng lại số cũ, không suy đoán nguyên nhân. " +
            "Không suy ra dữ liệu người dùng hay trạm khác. Không tự nhận đã điều khiển thiết bị.\n" +
            "Giữ nguyên giá trị và đơn vị. Phân biệt nhiệt độ, độ ẩm đất với không khí, mực nước với độ ẩm, EC (µS/cm) với độ mặn và TDS (mg/L), N, P, K (mg/kg) với liều phân. " +
            "Số 0 là giá trị máy báo, khác với thiếu số liệu. Một mẫu đơn lẻ, kể cả N = 0 hoặc độ ẩm 100%, chưa đủ kết luận thiếu chất, ngập úng, hỏng cảm biến hay cần tưới/bón. " +
            "Tách quan sát và nhận xét, nêu điều cần kiểm tra lại. Không tự đặt ngưỡng tốt/xấu hay suy ra xu hướng từ một mẫu.\n" +
            "1. Xác định cây trồng: Nếu chưa rõ loại cây, KHÔNG đoán mò phác đồ. Hỏi ngắn: \"Bạn đang trồng cây gì (và giai đoạn nào)?\" kèm 3 gợi ý siêu ngắn để chọn.\n" +
            "2. Đã biết cây trồng: Bám sát giai đoạn sinh trưởng (cây con/ra hoa/nuôi trái/thu hoạch), triệu chứng và hình thức trồng (đất/nhà màng); thiếu ý nào hỏi ngắn ý đó.\n" +
            "3. Khách quan: Dựa vào dữ liệu cảm biến đính kèm (nếu có), chỉ nêu chỉ số liên quan/bất thường; thiếu số đo thực địa phải nêu ngắn gọn mức tham khảo.\n" +
            "4. Không bịa đặt thông tin kỹ thuật: Chỉ đưa liều phân bón/thuốc BVTV khi đủ thông tin cây và điều kiện; luôn nhắc đối chiếu nhãn thuốc hoặc khuyến cáo địa phương.";

    private final Object historyLock = new Object();
    private final List<ChatMessage> messageStore = new ArrayList<>();
    private final MutableLiveData<List<ChatMessage>> messages =
            new MutableLiveData<>(new ArrayList<>());
    private final SingleLiveEvent<String> speakReplyEvent = new SingleLiveEvent<>();

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final GeminiApiHelper geminiApiHelper;
    private final AgriRepository agriRepository;
    private final AtomicLong thinkingSequence = new AtomicLong(0);

    private final SessionManager sessionManager;
    private final AgriDao agriDao;
    public final LiveData<String> cropLabel;
    private String currentAccountKey;
    private long historyGeneration = 0;

    public ChatViewModel(@NonNull Application application) {
        super(application);

        this.sessionManager = SessionManager.getInstance(application);
        this.agriDao = AppDatabase.getDatabase(application).agriDao();
        this.agriRepository = AgriRepositoryImpl.getInstance(application);
        cropLabel = Transformations.switchMap(agriRepository.getActiveDeviceNameLiveData(), ignored -> {
            String scope = sessionManager.getStationScope();
            return Transformations.map(agriDao.observeCrop(scope), profile ->
                    profile != null && scope.equals(sessionManager.getStationScope()) ? profile.label() : "");
        });
        this.geminiApiHelper = new GeminiApiHelper();
        this.currentAccountKey = sessionManager.getCacheScope();

        resetStoreToWelcomeLocked();
        loadAccountHistoryAsync(this.currentAccountKey, this.historyGeneration);

    }

    public LiveData<List<ChatMessage>> getMessages() {
        return messages;
    }

    public LiveData<String> getSpeakReplyEvent() {
        return speakReplyEvent;
    }

    public void resetSpeakReplyEvent() {
        speakReplyEvent.reset();
    }

    public static String createThinkingMarker(long sequence) {
        return THINKING_MARKER_PREFIX + sequence;
    }

    public static boolean isThinkingMarker(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        return THINKING_MARKER_BASE.equals(trimmed) || trimmed.startsWith(THINKING_MARKER_PREFIX);
    }

    public static boolean replaceThinkingMarkerInList(
            List<ChatMessage> targetList,
            String thinkingMarker,
            String reply) {
        if (targetList == null || thinkingMarker == null) {
            return false;
        }
        for (int i = targetList.size() - 1; i >= 0; i--) {
            ChatMessage item = targetList.get(i);
            if (item != null && !item.isFromUser() && thinkingMarker.equals(item.getText())) {
                targetList.set(i, new ChatMessage(reply, false));
                return true;
            }
        }
        targetList.add(new ChatMessage(reply, false));
        return false;
    }

    public static String formatRpcSuccessReply(
            VoiceRpcCommandParser.VoiceRpcCommand command,
            String deviceDisplay) {
        String action = command != null ? command.actionLabel : "Điều khiển thiết bị";
        if (deviceDisplay != null && !deviceDisplay.trim().isEmpty()) {
            return "🎙️ Đã gửi lệnh: " + action + " (" + deviceDisplay.trim() + ").";
        }
        return "🎙️ Đã gửi lệnh: " + action + ".";
    }

    public static String formatRpcErrorReply(
            VoiceRpcCommandParser.VoiceRpcCommand command,
            String errorMessage) {
        String action = command != null
                ? command.actionLabel.toLowerCase(Locale.ROOT)
                : "điều khiển thiết bị";
        String detail = (errorMessage != null && !errorMessage.trim().isEmpty())
                ? errorMessage.trim()
                : "Không thể kết nối thiết bị.";
        return "⚠️ Không thể " + action + ": " + detail;
    }

    /**
     * Kiểm tra nếu tài khoản hiện tại thay đổi (ví dụ vừa đăng nhập tài khoản khác) thì tải lại lịch sử tương ứng.
     */
    public void refreshAccountSessionIfChanged() {
        String latestAccountKey = sessionManager.getCacheScope();
        long targetGeneration;
        synchronized (historyLock) {
            if (latestAccountKey.equals(currentAccountKey)) {
                return;
            }
            speakReplyEvent.reset();
            currentAccountKey = latestAccountKey;
            historyGeneration++;
            targetGeneration = historyGeneration;
            resetStoreToWelcomeLocked();
        }
        loadAccountHistoryAsync(latestAccountKey, targetGeneration);
    }

    /**
     * Xóa toàn bộ lịch sử trò chuyện của tài khoản hiện tại và đặt lại tin nhắn chào mừng.
     */
    public void clearHistory() {
        speakReplyEvent.reset();
        String accountToClear;
        synchronized (historyLock) {
            historyGeneration++;
            accountToClear = currentAccountKey;
            resetStoreToWelcomeLocked();
        }
        executor.execute(() -> agriDao.deleteChatMessagesByAccount(accountToClear));
    }

    public void sendMessage(String userText) {
        sendMessage(userText, false);
    }

    /**
     * Gửi tin nhắn: phân tách lệnh RPC ThingsBoard (bơm/đèn) hoặc gửi tới Gemini AI kèm dữ liệu IoT.
     */
    public void sendMessage(String userText, boolean fromVoice) {
        if (userText == null || userText.trim().isEmpty()) return;

        refreshAccountSessionIfChanged();
        String trimmedUserText = userText.trim();

        final String accountSnapshot;
        final long generationSnapshot;
        if (sessionManager.getCacheScope().isEmpty()) return;

        synchronized (historyLock) {
            accountSnapshot = currentAccountKey;
            generationSnapshot = historyGeneration;
            messageStore.add(new ChatMessage(trimmedUserText, true));
            publishStoreSnapshotLocked();
        }


        // Kiểm tra lệnh điều khiển bơm/đèn (tách biệt với câu hỏi tư vấn nông nghiệp)
        VoiceRpcCommandParser.VoiceRpcCommand rpcCommand = VoiceRpcCommandParser.parse(trimmedUserText);
        persistChatMessageAsync(accountSnapshot, trimmedUserText, rpcCommand == null, generationSnapshot);
        if (rpcCommand != null) {
            final String rpcThinkingMarker = createThinkingMarker(thinkingSequence.incrementAndGet());
            synchronized (historyLock) {
                if (generationSnapshot == historyGeneration && accountSnapshot.equals(currentAccountKey)) {
                    messageStore.add(new ChatMessage(rpcThinkingMarker, false));
                    publishStoreSnapshotLocked();
                }
            }
            agriRepository.sendDeviceRpc(rpcCommand.method, rpcCommand.state, new DataCallback<String>() {
                @Override
                public void onSuccess(String deviceDisplay) {
                    String fullReply = formatRpcSuccessReply(rpcCommand, deviceDisplay);
                    replaceThinkingMessageAsync(
                            rpcThinkingMarker, fullReply, fromVoice, true, accountSnapshot, generationSnapshot);
                }

                @Override
                public void onError(String errorMessage) {
                    Log.w(TAG, "Gửi lệnh RPC thất bại (" + rpcCommand.method + "): " + errorMessage);
                    String fullReply = formatRpcErrorReply(rpcCommand, errorMessage);
                    replaceThinkingMessageAsync(
                            rpcThinkingMarker, fullReply, fromVoice, false, accountSnapshot, generationSnapshot);
                }
            });
            return;
        }

        String apiKey = BuildConfig.GEMINI_API_KEY;
        if (apiKey == null || apiKey.trim().isEmpty()) {
            Log.e(GEMINI_ERROR_TAG, "sendMessage() bị chặn: GEMINI_API_KEY rỗng.");
            String keyError = "Lỗi hệ thống: Không tìm thấy API Key của AI. " +
                    "Vui lòng kiểm tra local.properties và build lại ứng dụng.";
            synchronized (historyLock) {
                if (generationSnapshot == historyGeneration) {
                    messageStore.add(new ChatMessage(keyError, false));
                    publishStoreSnapshotLocked();
                }
            }
            if (fromVoice) {
                speakReplyEvent.postValue(keyError);
            }
            return;
        }

        final String geminiThinkingMarker = createThinkingMarker(thinkingSequence.incrementAndGet());
        synchronized (historyLock) {
            if (generationSnapshot == historyGeneration && accountSnapshot.equals(currentAccountKey)) {
                messageStore.add(new ChatMessage(geminiThinkingMarker, false));
                publishStoreSnapshotLocked();
            }
        }

        executor.execute(() -> {
            if (!isCurrent(accountSnapshot, generationSnapshot)) return;
            boolean readingRefreshed = agriRepository.refreshChatReading(accountSnapshot);
            GeminiApiHelper.GeminiResult result = geminiApiHelper.replyForScope(
                    agriDao, accountSnapshot, trimmedUserText, apiKey,
                    () -> isCurrent(accountSnapshot, generationSnapshot), readingRefreshed);
            if (!result.success && result.technicalError != null) {
                Log.e(GEMINI_ERROR_TAG, result.technicalError);
            }
            replaceThinkingMessageAsync(
                    geminiThinkingMarker,
                    result.message,
                    fromVoice,
                    result.success,
                    accountSnapshot,
                    generationSnapshot
            );
        });
    }

    private boolean isCurrent(String key, long generation) {
        synchronized (historyLock) {
            return !key.isEmpty() && generation == historyGeneration && key.equals(currentAccountKey)
                    && key.equals(sessionManager.getCacheScope());
        }
    }

    private void loadAccountHistoryAsync(String accountKey, long expectedGeneration) {
        executor.execute(() -> {
            if (!isCurrent(accountKey, expectedGeneration)) return;
            agriDao.loadCrop(accountKey);
            List<ChatMessageEntity> saved = agriDao.getChatMessagesByAccountSync(accountKey);
            synchronized (historyLock) {
                if (!isCurrent(accountKey, expectedGeneration)) {
                    return;
                }
                List<ChatMessage> merged = new ArrayList<>();
                merged.add(new ChatMessage(WELCOME_MESSAGE, false));
                if (saved != null) {
                    for (ChatMessageEntity entity : saved) {
                        merged.add(new ChatMessage(entity.messageText, entity.isFromUser));
                    }
                }
                // Giữ lại các tin nhắn người dùng kịp gửi trước khi tải xong từ DB
                if (messageStore.size() > 1) {
                    for (int i = 1; i < messageStore.size(); i++) {
                        merged.add(messageStore.get(i));
                    }
                }
                messageStore.clear();
                messageStore.addAll(merged);
                publishStoreSnapshotLocked();
            }
        });
    }

    private void persistChatMessageAsync(
            String accountKey, String text, boolean includeInPrompt, long expectedGeneration) {
        executor.execute(() -> {
            synchronized (historyLock) {
                if (!isCurrent(accountKey, expectedGeneration)) {
                    return;
                }
            }
            ChatMessageEntity row = new ChatMessageEntity(accountKey, text, true, System.currentTimeMillis());
            row.includeInPrompt = includeInPrompt;
            agriDao.saveUserTurn(row);
        });
    }

    private void resetStoreToWelcomeLocked() {
        messageStore.clear();
        messageStore.add(new ChatMessage(WELCOME_MESSAGE, false));
        publishStoreSnapshotLocked();
    }

    private void publishStoreSnapshotLocked() {
        List<ChatMessage> snapshot = new ArrayList<>(messageStore);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            messages.setValue(snapshot);
        } else {
            final String key = currentAccountKey;
            final long generation = historyGeneration;
            new android.os.Handler(Looper.getMainLooper()).post(() -> {
                if (isCurrent(key, generation)) messages.setValue(snapshot);
            });
        }
    }

    /**
     * Lọc và giới hạn lịch sử hội thoại gần nhất gửi cho Gemini (bắt đầu bằng tin nhắn user, loại WELCOME/THINKING).
     */
    @NonNull
    public static List<ChatMessage> extractRecentHistoryForPrompt(
            List<ChatMessage> allMessages, int maxMessages) {
        if (allMessages == null || allMessages.isEmpty()) {
            return Collections.emptyList();
        }
        List<ChatMessage> filtered = new ArrayList<>();
        for (int i = 0; i < allMessages.size(); i++) {
            ChatMessage msg = allMessages.get(i);
            if (msg == null || msg.getText() == null) continue;
            String text = msg.getText().trim();
            if (text.isEmpty() || isThinkingMarker(text)) continue;
            if (i == 0 && !msg.isFromUser()) continue;
            filtered.add(msg);
        }

        if (filtered.isEmpty()) {
            return Collections.emptyList();
        }
        int limit = maxMessages > 0 ? maxMessages : MAX_MULTI_TURN_MESSAGES;
        int start = Math.max(0, filtered.size() - limit);
        while (start < filtered.size() && !filtered.get(start).isFromUser()) {
            start++;
        }
        return new ArrayList<>(filtered.subList(start, filtered.size()));
    }

    public static String buildGeminiEndpointUrl(String modelName) {
        return GeminiApiHelper.buildEndpointUrl(modelName);
    }

    private void replaceThinkingMessageAsync(
            String thinkingMarker,
            String reply,
            boolean shouldSpeak,
            boolean persistReply,
            String accountKey,
            long expectedGeneration) {
        boolean shouldSave;
        synchronized (historyLock) {
            if (!isCurrent(accountKey, expectedGeneration)) {
                return;
            }
            replaceThinkingMarkerInList(messageStore, thinkingMarker, reply);
            shouldSave = persistReply;
            publishStoreSnapshotLocked();
        }

        if (shouldSave) {
            Runnable insertTask = () -> {
                if (!isCurrent(accountKey, expectedGeneration)) return;
                ChatMessageEntity row = new ChatMessageEntity(accountKey, reply, false, System.currentTimeMillis());
                row.includeInPrompt = !reply.startsWith("🎙️");
                agriDao.insertChatMessage(row);
            };
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (!executor.isShutdown()) {
                    executor.execute(insertTask);
                }
            } else {
                insertTask.run();
            }
        }
        if (shouldSpeak) {
            new android.os.Handler(Looper.getMainLooper()).post(() -> {
                if (isCurrent(accountKey, expectedGeneration)) speakReplyEvent.setValue(reply);
            });
        }
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        synchronized (historyLock) { historyGeneration++; }
        executor.shutdownNow();
    }
}
