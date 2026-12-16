package org.telegram.messenger;

import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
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

    private final Object lock = new Object();
    private final LinkedHashMap<Long, FilterRule> rules = new LinkedHashMap<>();
    private final ArrayList<String> globalKeywords = new ArrayList<>();
    private final ArrayList<String> globalKeywordsLower = new ArrayList<>();
    private boolean globalBotsOnly = true;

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
                        .apply();
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    private void notifyUpdated() {
        AndroidUtilities.runOnUIThread(() ->
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.messageFilterDidUpdate)
        );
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

    public void showEditRuleDialog(BaseFragment fragment, long peerId, Theme.ResourcesProvider resourcesProvider, Runnable onChanged) {
        if (fragment == null || fragment.getParentActivity() == null || peerId == 0) {
            return;
        }
        Context context = fragment.getParentActivity();
        FilterRule existing = getRule(peerId);
        final boolean[] hideAllState = new boolean[]{existing == null || existing.hideAll};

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

        final EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setHint(LocaleController.getString(R.string.MessageFilterKeywordsHint));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, resourcesProvider));
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editText.setMinLines(1);
        editText.setMaxLines(4);
        editText.setGravity(Gravity.TOP | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        if (existing != null && !existing.keywords.isEmpty()) {
            editText.setText(joinKeywords(existing.keywords));
        }
        container.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 8, 8, 4));

        TextView descView = new TextView(context);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        descView.setText(LocaleController.getString(R.string.MessageFilterKeywordsDescription));
        container.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 4, 8, 4));

        Runnable updateInputVisibility = () -> {
            int vis = hideAllState[0] ? android.view.View.GONE : android.view.View.VISIBLE;
            editText.setVisibility(vis);
            descView.setVisibility(vis);
        };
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
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(title);
        builder.setView(container);
        builder.setPositiveButton(LocaleController.getString(R.string.Save), (dialog, which) -> {
            ArrayList<String> kw = parseKeywords(editText.getText() != null ? editText.getText().toString() : "");
            if (!hideAllState[0] && kw.isEmpty()) {
                removeRule(peerId);
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.MessageFilterRemoved)).show();
                }
            } else {
                setRule(peerId, hideAllState[0], kw);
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
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(4));

        final EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setHint(LocaleController.getString(R.string.MessageFilterKeywordsHint));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint, resourcesProvider));
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editText.setMinLines(2);
        editText.setMaxLines(6);
        editText.setGravity(Gravity.TOP | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        editText.setText(joinKeywords(getGlobalKeywords()));
        editText.setSelection(editText.length());
        container.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView descView = new TextView(context);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        descView.setText(LocaleController.getString(R.string.MessageFilterGlobalKeywordsDescription));
        container.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(LocaleController.getString(R.string.MessageFilterGlobalKeywords));
        builder.setView(container);
        builder.setPositiveButton(LocaleController.getString(R.string.Save), (dialog, which) -> {
            setGlobalKeywords(parseKeywords(editText.getText() != null ? editText.getText().toString() : ""));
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
        editText.requestFocus();
        AndroidUtilities.showKeyboard(editText);
    }
}
