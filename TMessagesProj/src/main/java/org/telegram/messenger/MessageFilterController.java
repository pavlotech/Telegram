package org.telegram.messenger;

import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_keyboard;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.RadioColorCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

public class MessageFilterController extends BaseController {

    public static class FilterRule {
        public long peerId;
        public boolean hideAll = true;
        public String cachedName;
        public final ArrayList<String> keywords = new ArrayList<>();
        public final ArrayList<String> keywordsLower = new ArrayList<>();

        public void setKeywords(List<String> list) {
            keywords.clear();
            keywordsLower.clear();
            if (list == null) {
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                String kw = list.get(i);
                if (kw == null) {
                    continue;
                }
                String trimmed = kw.trim();
                if (!trimmed.isEmpty()) {
                    keywords.add(trimmed);
                    keywordsLower.add(trimmed.toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    private static final MessageFilterController[] instances = new MessageFilterController[UserConfig.MAX_ACCOUNT_COUNT];

    public static MessageFilterController getInstance(int accountNum) {
        MessageFilterController local = instances[accountNum];
        if (local == null) {
            synchronized (MessageFilterController.class) {
                local = instances[accountNum];
                if (local == null) {
                    local = new MessageFilterController(accountNum);
                    instances[accountNum] = local;
                }
            }
        }
        return local;
    }

    private static class FallbackEntry {
        long revision;
        int topMessageId;
        boolean loading;
        MessageObject fallbackMessage;
    }

    private final Object lock = new Object();
    private final LinkedHashMap<Long, FilterRule> rules = new LinkedHashMap<>();
    private final ArrayList<String> globalKeywords = new ArrayList<>();
    private final ArrayList<String> globalKeywordsLower = new ArrayList<>();
    private boolean globalBotsOnly = true;
    private boolean showMentionsFromFiltered = true;
    private final Object fallbackLock = new Object();
    private final HashMap<Long, FallbackEntry> fallbackCache = new HashMap<>();
    private long filterRevision = 0L;

    private MessageFilterController(int num) {
        super(num);
        load();
    }

    private SharedPreferences getPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("message_filter_" + currentAccount, Context.MODE_PRIVATE);
    }

    private void load() {
        synchronized (lock) {
            rules.clear();
            globalKeywords.clear();
            globalKeywordsLower.clear();
            if (ApplicationLoader.applicationContext == null) {
                return;
            }
            SharedPreferences prefs = getPrefs();
            globalBotsOnly = prefs.getBoolean("globalBotsOnly", true);
            showMentionsFromFiltered = prefs.getBoolean("showMentionsFromFiltered", true);
            String json = prefs.getString("config", null);
            if (TextUtils.isEmpty(json)) {
                return;
            }
            try {
                JSONObject root = new JSONObject(json);
                JSONArray rulesArr = root.optJSONArray("rules");
                if (rulesArr != null) {
                    for (int i = 0; i < rulesArr.length(); i++) {
                        JSONObject item = rulesArr.optJSONObject(i);
                        if (item == null) {
                            continue;
                        }
                        long peerId = item.optLong("peerId", 0);
                        if (peerId == 0) {
                            continue;
                        }
                        FilterRule rule = new FilterRule();
                        rule.peerId = peerId;
                        rule.hideAll = item.optBoolean("hideAll", true);
                        rule.cachedName = item.optString("cachedName", null);
                        JSONArray kwArr = item.optJSONArray("keywords");
                        ArrayList<String> kwList = new ArrayList<>();
                        if (kwArr != null) {
                            for (int j = 0; j < kwArr.length(); j++) {
                                String kw = kwArr.optString(j, null);
                                if (!TextUtils.isEmpty(kw)) {
                                    kwList.add(kw);
                                }
                            }
                        }
                        rule.setKeywords(kwList);
                        if (rule.hideAll || !rule.keywords.isEmpty()) {
                            rules.put(peerId, rule);
                        }
                    }
                }
                JSONArray globalArr = root.optJSONArray("globalKeywords");
                if (globalArr != null) {
                    for (int i = 0; i < globalArr.length(); i++) {
                        String kw = globalArr.optString(i, null);
                        if (kw != null) {
                            String trimmed = kw.trim();
                            if (!trimmed.isEmpty()) {
                                globalKeywords.add(trimmed);
                                globalKeywordsLower.add(trimmed.toLowerCase(Locale.ROOT));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    private void save() {
        synchronized (lock) {
            if (ApplicationLoader.applicationContext == null) {
                return;
            }
            try {
                JSONObject root = new JSONObject();
                JSONArray rulesArr = new JSONArray();
                for (FilterRule rule : rules.values()) {
                    JSONObject item = new JSONObject();
                    item.put("peerId", rule.peerId);
                    item.put("hideAll", rule.hideAll);
                    if (!TextUtils.isEmpty(rule.cachedName)) {
                        item.put("cachedName", rule.cachedName);
                    }
                    JSONArray kwArr = new JSONArray();
                    for (int i = 0; i < rule.keywords.size(); i++) {
                        kwArr.put(rule.keywords.get(i));
                    }
                    item.put("keywords", kwArr);
                    rulesArr.put(item);
                }
                root.put("rules", rulesArr);

                JSONArray globalArr = new JSONArray();
                for (int i = 0; i < globalKeywords.size(); i++) {
                    globalArr.put(globalKeywords.get(i));
                }
                root.put("globalKeywords", globalArr);

                getPrefs().edit()
                        .putString("config", root.toString())
                        .putBoolean("globalBotsOnly", globalBotsOnly)
                        .putBoolean("showMentionsFromFiltered", showMentionsFromFiltered)
                        .apply();
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    private void notifyUpdated() {
        synchronized (fallbackLock) {
            filterRevision++;
            fallbackCache.clear();
        }
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.messageFilterDidUpdate);
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.dialogsNeedReload);
        });
    }

    public boolean hasRule(long peerId) {
        if (peerId == 0) {
            return false;
        }
        synchronized (lock) {
            return rules.containsKey(peerId);
        }
    }

    public FilterRule getRule(long peerId) {
        if (peerId == 0) {
            return null;
        }
        synchronized (lock) {
            FilterRule existing = rules.get(peerId);
            if (existing == null) {
                return null;
            }
            FilterRule copy = new FilterRule();
            copy.peerId = existing.peerId;
            copy.hideAll = existing.hideAll;
            copy.cachedName = existing.cachedName;
            copy.setKeywords(existing.keywords);
            return copy;
        }
    }

    public ArrayList<FilterRule> getAllRules() {
        synchronized (lock) {
            ArrayList<FilterRule> list = new ArrayList<>(rules.size());
            for (FilterRule existing : rules.values()) {
                FilterRule copy = new FilterRule();
                copy.peerId = existing.peerId;
                copy.hideAll = existing.hideAll;
                copy.cachedName = existing.cachedName;
                copy.setKeywords(existing.keywords);
                list.add(copy);
            }
            return list;
        }
    }

    public int getTotalRulesCount() {
        synchronized (lock) {
            return rules.size() + (globalKeywords.isEmpty() ? 0 : 1);
        }
    }

    public int getPeerRulesCount() {
        synchronized (lock) {
            return rules.size();
        }
    }

    public ArrayList<String> getGlobalKeywords() {
        synchronized (lock) {
            return new ArrayList<>(globalKeywords);
        }
    }

    public boolean isGlobalBotsOnly() {
        synchronized (lock) {
            return globalBotsOnly;
        }
    }

    public void setGlobalBotsOnly(boolean botsOnly) {
        synchronized (lock) {
            globalBotsOnly = botsOnly;
            save();
        }
        notifyUpdated();
    }

    public boolean isShowMentionsFromFiltered() {
        synchronized (lock) {
            return showMentionsFromFiltered;
        }
    }

    public void setShowMentionsFromFiltered(boolean show) {
        synchronized (lock) {
            showMentionsFromFiltered = show;
            save();
        }
        notifyUpdated();
    }

    public void setGlobalKeywords(List<String> keywords) {
        synchronized (lock) {
            globalKeywords.clear();
            globalKeywordsLower.clear();
            if (keywords != null) {
                for (int i = 0; i < keywords.size(); i++) {
                    String kw = keywords.get(i);
                    if (kw != null) {
                        String trimmed = kw.trim();
                        if (!trimmed.isEmpty()) {
                            globalKeywords.add(trimmed);
                            globalKeywordsLower.add(trimmed.toLowerCase(Locale.ROOT));
                        }
                    }
                }
            }
            save();
        }
        notifyUpdated();
    }

    public void setRule(long peerId, boolean hideAll, List<String> keywords) {
        if (peerId == 0) {
            return;
        }
        String resolvedName = null;
        if (DialogObject.isUserDialog(peerId)) {
            TLRPC.User user = getMessagesController().getUser(peerId);
            if (user != null) {
                resolvedName = UserObject.getUserName(user);
            }
        } else {
            TLRPC.Chat chat = getMessagesController().getChat(-peerId);
            if (chat != null) {
                resolvedName = chat.title;
            }
        }
        synchronized (lock) {
            FilterRule prev = rules.get(peerId);
            FilterRule rule = new FilterRule();
            rule.peerId = peerId;
            rule.hideAll = hideAll;
            rule.cachedName = !TextUtils.isEmpty(resolvedName) ? resolvedName : (prev != null ? prev.cachedName : null);
            rule.setKeywords(keywords);
            if (!rule.hideAll && rule.keywords.isEmpty()) {
                rules.remove(peerId);
            } else {
                rules.put(peerId, rule);
            }
            save();
        }
        notifyUpdated();
    }

    public void removeRule(long peerId) {
        if (peerId == 0) {
            return;
        }
        synchronized (lock) {
            if (rules.remove(peerId) == null) {
                return;
            }
            save();
        }
        notifyUpdated();
    }

    public void clearAllRules() {
        synchronized (lock) {
            rules.clear();
            globalKeywords.clear();
            globalKeywordsLower.clear();
            save();
        }
        notifyUpdated();
    }

    public boolean hasActiveFilters() {
        synchronized (lock) {
            return !rules.isEmpty() || !globalKeywordsLower.isEmpty();
        }
    }

    public boolean shouldHideMessage(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isDateObject || messageObject.isVideoConversionObject || messageObject.type == MessageObject.TYPE_LOADING) {
            return false;
        }
        if (messageObject.isOutOwner() && messageObject.messageOwner.via_bot_id == 0) {
            return false;
        }

        long senderId = messageObject.getSenderId();
        if (senderId == 0 && !messageObject.isOut()) {
            long dialogId = messageObject.getDialogId();
            if (DialogObject.isUserDialog(dialogId)) {
                senderId = dialogId;
            } else if (messageObject.messageOwner.peer_id != null && messageObject.messageOwner.peer_id.channel_id != 0) {
                senderId = -messageObject.messageOwner.peer_id.channel_id;
            }
        }
        long viaBotId = messageObject.messageOwner.via_bot_id;

        FilterRule senderRule = null;
        FilterRule viaBotRule = null;
        ArrayList<String> globalKwSnapshot = null;
        boolean botsOnlySnapshot;
        boolean showMentionsSnapshot;

        synchronized (lock) {
            if (rules.isEmpty() && globalKeywordsLower.isEmpty()) {
                return false;
            }
            if (senderId != 0) {
                senderRule = rules.get(senderId);
            }
            if (viaBotId != 0 && viaBotId != senderId && !messageObject.isOut()) {
                viaBotRule = rules.get(viaBotId);
            }
            if (!globalKeywordsLower.isEmpty() && !messageObject.isOut()) {
                globalKwSnapshot = new ArrayList<>(globalKeywordsLower);
            }
            botsOnlySnapshot = globalBotsOnly;
            showMentionsSnapshot = showMentionsFromFiltered;
        }

        if (showMentionsSnapshot && isMentioningCurrentUser(messageObject)) {
            return false;
        }

        if (senderRule != null) {
            if (senderRule.hideAll) {
                return true;
            }
            if (!senderRule.keywordsLower.isEmpty() && matchesKeywords(messageObject, senderRule.keywordsLower)) {
                return true;
            }
        }
        if (viaBotRule != null) {
            if (viaBotRule.hideAll) {
                return true;
            }
            if (!viaBotRule.keywordsLower.isEmpty() && matchesKeywords(messageObject, viaBotRule.keywordsLower)) {
                return true;
            }
        }

        if (globalKwSnapshot != null && !globalKwSnapshot.isEmpty()) {
            boolean applyGlobal = !botsOnlySnapshot;
            if (!applyGlobal) {
                if (viaBotId != 0) {
                    applyGlobal = true;
                } else if (senderId > 0) {
                    TLRPC.User user = getMessagesController().getUser(senderId);
                    if (user != null && user.bot) {
                        applyGlobal = true;
                    }
                }
            }
            if (applyGlobal && matchesKeywords(messageObject, globalKwSnapshot)) {
                return true;
            }
        }

        return false;
    }

    private boolean isMentioningCurrentUser(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.messageOwner.mentioned) {
            return true;
        }
        if (messageObject.replyMessageObject != null && messageObject.replyMessageObject.isOutOwner()) {
            return true;
        }
        long myUserId = UserConfig.getInstance(currentAccount).getClientUserId();
        if (messageObject.messageOwner.entities != null) {
            for (int i = 0; i < messageObject.messageOwner.entities.size(); i++) {
                TLRPC.MessageEntity entity = messageObject.messageOwner.entities.get(i);
                if (entity instanceof TLRPC.TL_messageEntityMentionName) {
                    if (((TLRPC.TL_messageEntityMentionName) entity).user_id == myUserId) {
                        return true;
                    }
                } else if (entity instanceof TLRPC.TL_inputMessageEntityMentionName) {
                    TLRPC.InputUser inputUser = ((TLRPC.TL_inputMessageEntityMentionName) entity).user_id;
                    if (inputUser != null && inputUser.user_id == myUserId) {
                        return true;
                    }
                }
            }
        }
        TLRPC.User me = UserConfig.getInstance(currentAccount).getCurrentUser();
        if (me != null) {
            String rawText = !TextUtils.isEmpty(messageObject.messageOwner.message)
                    ? messageObject.messageOwner.message
                    : (messageObject.caption != null ? messageObject.caption.toString() : null);
            if (!TextUtils.isEmpty(rawText)) {
                String lowerText = rawText.toLowerCase(Locale.ROOT);
                if (!TextUtils.isEmpty(me.username) && containsMentionHandle(lowerText, me.username)) {
                    return true;
                }
                if (me.usernames != null) {
                    for (int i = 0; i < me.usernames.size(); i++) {
                        TLRPC.TL_username un = me.usernames.get(i);
                        if (un != null && un.active && !TextUtils.isEmpty(un.username) && containsMentionHandle(lowerText, un.username)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean containsMentionHandle(String lowerText, String username) {
        String needle = "@" + username.toLowerCase(Locale.ROOT);
        int idx = lowerText.indexOf(needle);
        while (idx >= 0) {
            int after = idx + needle.length();
            if (after >= lowerText.length()) {
                return true;
            }
            char next = lowerText.charAt(after);
            if (!Character.isLetterOrDigit(next) && next != '_') {
                return true;
            }
            idx = lowerText.indexOf(needle, idx + 1);
        }
        return false;
    }

    public MessageObject resolveDialogDisplayMessage(long dialogId, MessageObject topMessage) {
        if (dialogId == 0 || topMessage == null || topMessage.messageOwner == null) {
            return null;
        }
        final int topMsgId = topMessage.getId();
        final int topMsgDate = topMessage.messageOwner.date;
        final long currentRev;

        synchronized (fallbackLock) {
            currentRev = filterRevision;
            FallbackEntry cached = fallbackCache.get(dialogId);
            if (cached != null && cached.revision == currentRev && cached.topMessageId == topMsgId) {
                if (!cached.loading) {
                    if (cached.fallbackMessage != null && shouldHideMessage(cached.fallbackMessage)) {
                        cached.fallbackMessage = null;
                    }
                    return cached.fallbackMessage;
                }
                return null;
            }
            FallbackEntry entry = new FallbackEntry();
            entry.revision = currentRev;
            entry.topMessageId = topMsgId;
            entry.loading = true;
            fallbackCache.put(dialogId, entry);
        }

        MessagesStorage.getInstance(currentAccount).getStorageQueue().postRunnable(() -> {
            MessageObject found = null;
            SQLiteCursor cursor = null;
            try {
                SQLiteDatabase database = MessagesStorage.getInstance(currentAccount).getDatabase();
                if (database != null) {
                    cursor = database.queryFinalized(
                            "SELECT mid, data, date, send_state, read_state FROM messages_v2 WHERE uid = ? ORDER BY date DESC, mid DESC LIMIT 40",
                            dialogId
                    );
                    while (cursor.next()) {
                        int mid = cursor.intValue(0);
                        int date = cursor.intValue(2);
                        if (mid == topMsgId) {
                            continue;
                        }
                        if (topMsgId > 0 && mid > 0 && mid > topMsgId) {
                            continue;
                        }
                        if (topMsgDate > 0 && date > topMsgDate) {
                            continue;
                        }
                        NativeByteBuffer data = cursor.byteBufferValue(1);
                        if (data == null) {
                            continue;
                        }
                        int magic = data.readInt32(false);
                        TLRPC.Message msg = TLRPC.Message.TLdeserialize(data, magic, false);
                        if (msg != null) {
                            msg.readAttachPath(data, UserConfig.getInstance(currentAccount).clientUserId);
                        }
                        data.reuse();
                        if (msg == null || msg.action instanceof TLRPC.TL_messageActionHistoryClear) {
                            continue;
                        }
                        msg.id = mid;
                        msg.date = date;
                        msg.dialog_id = dialogId;
                        msg.send_state = cursor.intValue(3);
                        MessageObject.setUnreadFlags(msg, cursor.intValue(4));

                        long fromUid = msg.from_id != null ? msg.from_id.user_id : 0;
                        if (fromUid != 0 && getMessagesController().getUser(fromUid) == null) {
                            ArrayList<TLRPC.User> loaded = MessagesStorage.getInstance(currentAccount).getUsers(new ArrayList<>(Collections.singletonList(fromUid)));
                            if (loaded != null && !loaded.isEmpty()) {
                                getMessagesController().putUsers(loaded, true);
                            }
                        }

                        MessageObject candidate = new MessageObject(currentAccount, msg, false, true);
                        if (!shouldHideMessage(candidate)) {
                            found = candidate;
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                if (cursor != null) {
                    cursor.dispose();
                }
            }

            boolean shouldNotify = false;
            synchronized (fallbackLock) {
                FallbackEntry entry = fallbackCache.get(dialogId);
                if (entry != null && entry.revision == currentRev && entry.topMessageId == topMsgId) {
                    entry.fallbackMessage = found;
                    entry.loading = false;
                    shouldNotify = found != null;
                }
            }
            if (shouldNotify) {
                AndroidUtilities.runOnUIThread(() ->
                        NotificationCenter.getInstance(currentAccount).postNotificationName(
                                NotificationCenter.updateInterfaces,
                                MessagesController.UPDATE_MASK_NEW_MESSAGE
                        )
                );
            }
        });
        return null;
    }

    private boolean matchesKeywords(MessageObject obj, List<String> keywordsLower) {
        if (keywordsLower == null || keywordsLower.isEmpty()) {
            return false;
        }
        String text = extractSearchableText(obj);
        if (TextUtils.isEmpty(text)) {
            return false;
        }
        for (int i = 0; i < keywordsLower.size(); i++) {
            String kw = keywordsLower.get(i);
            if (!kw.isEmpty() && text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private String extractSearchableText(MessageObject obj) {
        StringBuilder sb = new StringBuilder();
        TLRPC.Message msg = obj.messageOwner;
        if (!TextUtils.isEmpty(msg.message)) {
            sb.append(msg.message).append('\n');
        } else {
            if (!TextUtils.isEmpty(obj.messageText)) {
                sb.append(obj.messageText).append('\n');
            }
            if (!TextUtils.isEmpty(obj.caption)) {
                sb.append(obj.caption).append('\n');
            }
        }
        if (msg.media != null) {
            if (msg.media.webpage != null) {
                if (!TextUtils.isEmpty(msg.media.webpage.title)) {
                    sb.append(msg.media.webpage.title).append('\n');
                }
                if (!TextUtils.isEmpty(msg.media.webpage.description)) {
                    sb.append(msg.media.webpage.description).append('\n');
                }
                if (!TextUtils.isEmpty(msg.media.webpage.site_name)) {
                    sb.append(msg.media.webpage.site_name).append('\n');
                }
                if (!TextUtils.isEmpty(msg.media.webpage.url)) {
                    sb.append(msg.media.webpage.url).append('\n');
                }
            }
            if (msg.media instanceof TLRPC.TL_messageMediaPoll) {
                TLRPC.TL_messageMediaPoll pollMedia = (TLRPC.TL_messageMediaPoll) msg.media;
                if (pollMedia.poll != null) {
                    if (pollMedia.poll.question != null && !TextUtils.isEmpty(pollMedia.poll.question.text)) {
                        sb.append(pollMedia.poll.question.text).append('\n');
                    }
                    if (pollMedia.poll.answers != null) {
                        for (int i = 0; i < pollMedia.poll.answers.size(); i++) {
                            TLRPC.PollAnswer ans = pollMedia.poll.answers.get(i);
                            if (ans != null && ans.text != null && !TextUtils.isEmpty(ans.text.text)) {
                                sb.append(ans.text.text).append('\n');
                            }
                        }
                    }
                }
            }
            if (msg.media.document != null) {
                String fileName = FileLoader.getDocumentFileName(msg.media.document);
                if (!TextUtils.isEmpty(fileName)) {
                    sb.append(fileName).append('\n');
                }
            }
        }
        if (msg.reply_markup instanceof TLRPC.TL_replyInlineMarkup) {
            TLRPC.TL_replyInlineMarkup inlineMarkup = (TLRPC.TL_replyInlineMarkup) msg.reply_markup;
            if (inlineMarkup.rows != null) {
                for (int r = 0; r < inlineMarkup.rows.size(); r++) {
                    TL_keyboard.KeyboardInlineButtonRow row = inlineMarkup.rows.get(r);
                    if (row == null || row.buttons == null) {
                        continue;
                    }
                    for (int b = 0; b < row.buttons.size(); b++) {
                        TL_keyboard.KeyboardInlineButton btn = row.buttons.get(b);
                        if (btn != null) {
                            if (!TextUtils.isEmpty(btn.text)) {
                                sb.append(btn.text).append('\n');
                            }
                            if (btn.type instanceof TL_keyboard.TL_inlineButtonTypeUrl) {
                                String url = ((TL_keyboard.TL_inlineButtonTypeUrl) btn.type).url;
                                if (!TextUtils.isEmpty(url)) {
                                    sb.append(url).append('\n');
                                }
                            }
                        }
                    }
                }
            }
        }
        return sb.length() == 0 ? "" : sb.toString().toLowerCase(Locale.ROOT);
    }

    public static ArrayList<String> parseKeywords(String raw) {
        ArrayList<String> result = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) {
            return result;
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        String[] parts = raw.split("[,;\\n\\r]+");
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && seen.add(trimmed.toLowerCase(Locale.ROOT))) {
                result.add(trimmed);
            }
        }
        return result;
    }

    public static String joinKeywords(List<String> keywords) {
        if (keywords == null || keywords.isEmpty()) {
            return "";
        }
        return TextUtils.join(", ", keywords);
    }

    private static void addUniqueKeywords(List<String> dest, String raw) {
        ArrayList<String> parsed = parseKeywords(raw);
        for (int i = 0; i < parsed.size(); i++) {
            String candidate = parsed.get(i);
            boolean exists = false;
            for (int j = 0; j < dest.size(); j++) {
                if (dest.get(j).equalsIgnoreCase(candidate)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                dest.add(candidate);
            }
        }
    }

    private View buildKeywordListEditor(
            Context context,
            List<String> initialKeywords,
            String descriptionText,
            Theme.ResourcesProvider resourcesProvider,
            ArrayList<String> workingKeywords,
            Runnable[] outFlushInput
    ) {
        workingKeywords.clear();
        if (initialKeywords != null) {
            for (int i = 0; i < initialKeywords.size(); i++) {
                addUniqueKeywords(workingKeywords, initialKeywords.get(i));
            }
        }

        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);

        LinearLayout inputRow = new LinearLayout(context);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditTextBoldCursor inputField = new EditTextBoldCursor(context);
        inputField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        inputField.setHint(LocaleController.getString(R.string.MessageFilterKeywordInputHint));
        inputField.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, resourcesProvider));
        inputField.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        inputField.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        inputField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        inputField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        inputField.setSingleLine(true);
        inputRow.addView(inputField, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1.0f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

        TextView addButton = new TextView(context);
        addButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        addButton.setTypeface(AndroidUtilities.bold());
        addButton.setGravity(Gravity.CENTER);
        addButton.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider));
        addButton.setText(LocaleController.getString(R.string.MessageFilterAddKeywordButton));
        addButton.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(8), AndroidUtilities.dp(14), AndroidUtilities.dp(8));
        addButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                AndroidUtilities.dp(8),
                Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed, resourcesProvider)
        ));
        inputRow.addView(addButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));

        wrapper.addView(inputRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 8));

        TextView countHeader = new TextView(context);
        countHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        countHeader.setTypeface(AndroidUtilities.bold());
        countHeader.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        wrapper.addView(countHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 4));

        ScrollView scrollView = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxHeight = AndroidUtilities.dp(200);
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                int cappedSpec = MeasureSpec.makeMeasureSpec(mode == MeasureSpec.UNSPECIFIED ? maxHeight : Math.min(size, maxHeight), MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, cappedSpec);
            }
        };
        LinearLayout listContainer = new LinearLayout(context);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(listContainer, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        wrapper.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final Runnable[] refreshHolder = new Runnable[1];
        refreshHolder[0] = () -> {
            countHeader.setText(LocaleController.formatString("MessageFilterKeywordsTitle", R.string.MessageFilterKeywordsTitle, workingKeywords.size()));
            listContainer.removeAllViews();
            if (workingKeywords.isEmpty()) {
                TextView emptyView = new TextView(context);
                emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
                emptyView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
                emptyView.setText(LocaleController.getString(R.string.MessageFilterKeywordsListEmpty));
                emptyView.setPadding(AndroidUtilities.dp(4), AndroidUtilities.dp(8), AndroidUtilities.dp(4), AndroidUtilities.dp(8));
                listContainer.addView(emptyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                return;
            }
            for (int i = 0; i < workingKeywords.size(); i++) {
                final int index = i;
                String kw = workingKeywords.get(i);

                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(4), AndroidUtilities.dp(4));
                row.setBackground(Theme.createRoundRectDrawable(
                        AndroidUtilities.dp(8),
                        Theme.multAlpha(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider), 0.06f)
                ));

                TextView kwText = new TextView(context);
                kwText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                kwText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
                kwText.setText(kw);
                kwText.setSingleLine(false);
                kwText.setMaxLines(2);
                row.addView(kwText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1.0f, Gravity.CENTER_VERTICAL, 0, 2, 4, 2));

                ImageView deleteBtn = new ImageView(context);
                deleteBtn.setScaleType(ImageView.ScaleType.CENTER);
                deleteBtn.setImageResource(R.drawable.msg_delete);
                deleteBtn.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_text_RedRegular, resourcesProvider), PorterDuff.Mode.MULTIPLY));
                deleteBtn.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), 1));
                deleteBtn.setContentDescription(LocaleController.getString(R.string.Delete));
                deleteBtn.setOnClickListener(v -> {
                    if (index >= 0 && index < workingKeywords.size()) {
                        workingKeywords.remove(index);
                        refreshHolder[0].run();
                    }
                });
                row.addView(deleteBtn, LayoutHelper.createLinear(36, 36, Gravity.CENTER_VERTICAL));

                listContainer.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 3));
            }
        };
        refreshHolder[0].run();

        Runnable flushInput = () -> {
            if (inputField.getText() == null) {
                return;
            }
            String text = inputField.getText().toString();
            if (!TextUtils.isEmpty(text.trim())) {
                addUniqueKeywords(workingKeywords, text);
                inputField.setText("");
                refreshHolder[0].run();
            }
        };
        outFlushInput[0] = flushInput;

        addButton.setOnClickListener(v -> flushInput.run());
        inputField.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                flushInput.run();
                return true;
            }
            return false;
        });

        TextView descView = new TextView(context);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        descView.setText(descriptionText);
        wrapper.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 2));

        return wrapper;
    }

    public void showEditRuleDialog(BaseFragment fragment, long peerId, Theme.ResourcesProvider resourcesProvider, Runnable onChanged) {
        if (fragment == null || fragment.getParentActivity() == null || peerId == 0) {
            return;
        }
        Context context = fragment.getParentActivity();
        FilterRule existing = getRule(peerId);
        final boolean[] hideAllState = new boolean[]{existing == null || existing.hideAll};
        final ArrayList<String> workingKeywords = new ArrayList<>();
        final Runnable[] flushInputHolder = new Runnable[1];

        String title;
        if (DialogObject.isUserDialog(peerId)) {
            TLRPC.User user = getMessagesController().getUser(peerId);
            title = user != null ? UserObject.getUserName(user) : LocaleController.getString(R.string.MessageFilter);
        } else {
            TLRPC.Chat chat = getMessagesController().getChat(-peerId);
            title = chat != null ? chat.title : LocaleController.getString(R.string.MessageFilter);
        }

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(4), AndroidUtilities.dp(16), AndroidUtilities.dp(4));

        RadioColorCell hideAllCell = new RadioColorCell(context, resourcesProvider);
        hideAllCell.setCheckColor(Theme.getColor(Theme.key_radioBackground, resourcesProvider), Theme.getColor(Theme.key_dialogRadioBackgroundChecked, resourcesProvider));
        hideAllCell.setTextAndValue(LocaleController.getString(R.string.MessageFilterHideAll), hideAllState[0]);
        container.addView(hideAllCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        RadioColorCell keywordsModeCell = new RadioColorCell(context, resourcesProvider);
        keywordsModeCell.setCheckColor(Theme.getColor(Theme.key_radioBackground, resourcesProvider), Theme.getColor(Theme.key_dialogRadioBackgroundChecked, resourcesProvider));
        keywordsModeCell.setTextAndValue(LocaleController.getString(R.string.MessageFilterHideByKeywords), !hideAllState[0]);
        container.addView(keywordsModeCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        View keywordEditor = buildKeywordListEditor(
                context,
                existing != null ? existing.keywords : null,
                LocaleController.getString(R.string.MessageFilterKeywordsDescription),
                resourcesProvider,
                workingKeywords,
                flushInputHolder
        );
        container.addView(keywordEditor, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 4, 8, 4));

        Runnable updateInputVisibility = () ->
                keywordEditor.setVisibility(hideAllState[0] ? View.GONE : View.VISIBLE);
        updateInputVisibility.run();

        hideAllCell.setOnClickListener(v -> {
            hideAllState[0] = true;
            hideAllCell.setChecked(true, true);
            keywordsModeCell.setChecked(false, true);
            updateInputVisibility.run();
        });
        keywordsModeCell.setOnClickListener(v -> {
            hideAllState[0] = false;
            hideAllCell.setChecked(false, true);
            keywordsModeCell.setChecked(true, true);
            updateInputVisibility.run();
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(title);
        builder.setView(container);
        builder.setPositiveButton(LocaleController.getString(R.string.Save), (dialog, which) -> {
            if (flushInputHolder[0] != null) {
                flushInputHolder[0].run();
            }
            if (!hideAllState[0] && workingKeywords.isEmpty()) {
                removeRule(peerId);
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.MessageFilterRemoved)).show();
                }
            } else {
                setRule(peerId, hideAllState[0], workingKeywords);
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.MessageFilterSaved)).show();
                }
            }
            if (onChanged != null) {
                onChanged.run();
            }
        });
        if (existing != null) {
            builder.setNeutralButton(LocaleController.getString(R.string.MessageFilterRemove), (dialog, which) -> {
                removeRule(peerId);
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.MessageFilterRemoved)).show();
                }
                if (onChanged != null) {
                    onChanged.run();
                }
            });
        }
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);
        if (existing != null) {
            TextView neutralBtn = (TextView) dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
            if (neutralBtn != null) {
                ThemeBind.textColor(neutralBtn, Theme.key_text_RedBold, resourcesProvider);
            }
        }
    }

    public void showEditGlobalKeywordsDialog(BaseFragment fragment, Theme.ResourcesProvider resourcesProvider, Runnable onChanged) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final ArrayList<String> workingKeywords = new ArrayList<>();
        final Runnable[] flushInputHolder = new Runnable[1];

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(6), AndroidUtilities.dp(20), AndroidUtilities.dp(4));

        View keywordEditor = buildKeywordListEditor(
                context,
                getGlobalKeywords(),
                LocaleController.getString(R.string.MessageFilterGlobalKeywordsDescription),
                resourcesProvider,
                workingKeywords,
                flushInputHolder
        );
        container.addView(keywordEditor, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(LocaleController.getString(R.string.MessageFilterGlobalKeywords));
        builder.setView(container);
        builder.setPositiveButton(LocaleController.getString(R.string.Save), (dialog, which) -> {
            if (flushInputHolder[0] != null) {
                flushInputHolder[0].run();
            }
            setGlobalKeywords(workingKeywords);
            if (BulletinFactory.canShowBulletin(fragment)) {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.MessageFilterSaved)).show();
            }
            if (onChanged != null) {
                onChanged.run();
            }
        });
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);
    }
}
