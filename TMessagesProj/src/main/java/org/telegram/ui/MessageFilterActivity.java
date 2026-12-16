package org.telegram.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageFilterController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.ActionBar.ThemeDescription;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.ManageChatTextCell;
import org.telegram.ui.Cells.ManageChatUserCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;

public class MessageFilterActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    private RecyclerListView listView;
    private ListAdapter listViewAdapter;
    private ArrayList<MessageFilterController.FilterRule> rules = new ArrayList<>();

    private int rowCount;
    private int addUserRow;
    private int globalKeywordsRow;
    private int globalBotsOnlyRow;
    private int globalInfoRow;
    private int showMentionsRow;
    private int showMentionsInfoRow;
    private int usersHeaderRow;
    private int usersStartRow;
    private int usersEndRow;
    private int usersInfoRow;
    private int clearAllRow;

    @Override
    public boolean onFragmentCreate() {
        super.onFragmentCreate();
        NotificationCenter.getInstance(currentAccount).addWeakObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getInstance(currentAccount).addWeakObserver(this, NotificationCenter.messageFilterDidUpdate);
        return true;
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.messageFilterDidUpdate);
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(LocaleController.getString(R.string.MessageFilter));
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        fragmentView = new FrameLayout(context);
        FrameLayout frameLayout = (FrameLayout) fragmentView;

        listView = new RecyclerListView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        listView.setItemSelectorColorProvider(position -> {
            if (position == clearAllRow) {
                return Theme.multAlpha(Theme.getColor(Theme.key_text_RedRegular), .12f);
            }
            return null;
        });
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(listViewAdapter = new ListAdapter(context));
        listView.setVerticalScrollbarPosition(LocaleController.isRTL ? RecyclerListView.SCROLLBAR_POSITION_LEFT : RecyclerListView.SCROLLBAR_POSITION_RIGHT);
        frameLayout.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        listView.setOnItemClickListener((view, position) -> {
            MessageFilterController controller = MessageFilterController.getInstance(currentAccount);
            if (position == addUserRow) {
                presentFragment(new DialogOrContactPickerActivity().setOnUserSelected(user -> {
                    if (user != null) {
                        AndroidUtilities.runOnUIThread(() ->
                            controller.showEditRuleDialog(MessageFilterActivity.this, user.id, getResourceProvider(), this::updateRows),
                            150
                        );
                    }
                }));
            } else if (position == globalKeywordsRow) {
                controller.showEditGlobalKeywordsDialog(this, getResourceProvider(), this::updateRows);
            } else if (position == globalBotsOnlyRow) {
                boolean next = !controller.isGlobalBotsOnly();
                controller.setGlobalBotsOnly(next);
                if (view instanceof TextCheckCell) {
                    ((TextCheckCell) view).setChecked(next);
                }
            } else if (position == showMentionsRow) {
                boolean next = !controller.isShowMentionsFromFiltered();
                controller.setShowMentionsFromFiltered(next);
                if (view instanceof TextCheckCell) {
                    ((TextCheckCell) view).setChecked(next);
                }
            } else if (position >= usersStartRow && position < usersEndRow) {
                MessageFilterController.FilterRule rule = rules.get(position - usersStartRow);
                controller.showEditRuleDialog(this, rule.peerId, getResourceProvider(), this::updateRows);
            } else if (position == clearAllRow) {
                if (getParentActivity() == null) {
                    return;
                }
                AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
                builder.setTitle(LocaleController.getString(R.string.MessageFilterClearAll));
                builder.setMessage(LocaleController.getString(R.string.MessageFilterClearAllAlert));
                builder.setPositiveButton(LocaleController.getString(R.string.Delete), (dialog, which) -> {
                    controller.clearAllRules();
                    updateRows();
                });
                builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
                AlertDialog alert = builder.create();
                showDialog(alert);
                TextView button = (TextView) alert.getButton(DialogInterface.BUTTON_POSITIVE);
                if (button != null) {
                    ThemeBind.textColor(button, Theme.key_text_RedBold);
                }
            }
        });

        listView.setOnItemLongClickListener((view, position) -> {
            if (position >= usersStartRow && position < usersEndRow) {
                MessageFilterController.FilterRule rule = rules.get(position - usersStartRow);
                showRuleOptions(rule, view);
                return true;
            }
            return false;
        });

        updateRows();
        return fragmentView;
    }

    private void showRuleOptions(MessageFilterController.FilterRule rule, View view) {
        if (getParentActivity() == null || rule == null) {
            return;
        }
        ItemOptions.makeOptions(this, view)
                .setScrimViewBackground(new ColorDrawable(Theme.getColor(Theme.key_windowBackgroundWhite)))
                .add(R.drawable.msg_edit, LocaleController.getString(R.string.Edit), () ->
                        MessageFilterController.getInstance(currentAccount).showEditRuleDialog(this, rule.peerId, getResourceProvider(), this::updateRows))
                .add(R.drawable.msg_openprofile, LocaleController.getString(R.string.OpenProfile), () -> {
                    Bundle args = new Bundle();
                    if (DialogObject.isUserDialog(rule.peerId)) {
                        args.putLong("user_id", rule.peerId);
                    } else {
                        args.putLong("chat_id", -rule.peerId);
                    }
                    presentFragment(new ProfileActivity(args));
                })
                .add(R.drawable.msg_delete, LocaleController.getString(R.string.MessageFilterRemove), true, () -> {
                    MessageFilterController.getInstance(currentAccount).removeRule(rule.peerId);
                    if (BulletinFactory.canShowBulletin(this)) {
                        BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, LocaleController.getString(R.string.MessageFilterRemoved)).show();
                    }
                    updateRows();
                })
                .setMinWidth(190)
                .show();
    }

    private void updateRows() {
        MessageFilterController controller = MessageFilterController.getInstance(currentAccount);
        rules = controller.getAllRules();

        rowCount = 0;
        addUserRow = rowCount++;
        globalKeywordsRow = rowCount++;
        globalBotsOnlyRow = rowCount++;
        globalInfoRow = rowCount++;
        showMentionsRow = rowCount++;
        showMentionsInfoRow = rowCount++;

        if (!rules.isEmpty()) {
            usersHeaderRow = rowCount++;
            usersStartRow = rowCount;
            rowCount += rules.size();
            usersEndRow = rowCount;
            usersInfoRow = rowCount++;
            clearAllRow = rowCount++;
        } else {
            usersHeaderRow = -1;
            usersStartRow = -1;
            usersEndRow = -1;
            usersInfoRow = rowCount++;
            clearAllRow = -1;
        }

        if (listViewAdapter != null) {
            listViewAdapter.notifyDataSetChanged();
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.updateInterfaces) {
            int mask = (Integer) args[0];
            if ((mask & MessagesController.UPDATE_MASK_AVATAR) != 0 || (mask & MessagesController.UPDATE_MASK_NAME) != 0) {
                updateVisibleRows(mask);
            }
        } else if (id == NotificationCenter.messageFilterDidUpdate) {
            updateRows();
        }
    }

    private void updateVisibleRows(int mask) {
        if (listView == null) {
            return;
        }
        int count = listView.getChildCount();
        for (int a = 0; a < count; a++) {
            View child = listView.getChildAt(a);
            if (child instanceof ManageChatUserCell) {
                ((ManageChatUserCell) child).update(mask);
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        updateRows();
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {

        private final Context mContext;

        public ListAdapter(Context context) {
            mContext = context;
        }

        @Override
        public int getItemCount() {
            return rowCount;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int type = holder.getItemViewType();
            return type == 0 || type == 2 || type == 4 || type == 5 || type == 6;
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view;
            switch (viewType) {
                case 0:
                    ManageChatUserCell userCell = new ManageChatUserCell(mContext, 7, 6, true);
                    userCell.setDelegate((cell, click) -> {
                        if (click && cell.getTag() instanceof MessageFilterController.FilterRule) {
                            showRuleOptions((MessageFilterController.FilterRule) cell.getTag(), cell);
                        }
                        return true;
                    });
                    view = userCell;
                    break;
                case 1:
                    view = new TextInfoPrivacyCell(mContext);
                    break;
                case 2:
                    view = new ManageChatTextCell(mContext);
                    break;
                case 3:
                default:
                    HeaderCell headerCell = new HeaderCell(mContext, Theme.key_windowBackgroundWhiteBlueHeader, 21, 11, false);
                    headerCell.setHeight(43);
                    view = headerCell;
                    break;
                case 4:
                    TextCell textCell = new TextCell(mContext);
                    textCell.setColors(-1, Theme.key_text_RedRegular);
                    view = textCell;
                    break;
                case 5:
                    view = new TextSettingsCell(mContext);
                    break;
                case 6:
                    view = new TextCheckCell(mContext);
                    break;
            }
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            MessageFilterController controller = MessageFilterController.getInstance(currentAccount);
            switch (holder.getItemViewType()) {
                case 0: {
                    ManageChatUserCell userCell = (ManageChatUserCell) holder.itemView;
                    MessageFilterController.FilterRule rule = rules.get(position - usersStartRow);
                    userCell.setTag(rule);
                    String subtitle;
                    if (rule.hideAll) {
                        subtitle = LocaleController.getString(R.string.MessageFilterAllHiddenSubtitle);
                    } else {
                        subtitle = LocaleController.formatString("MessageFilterKeywordsSubtitle", R.string.MessageFilterKeywordsSubtitle, MessageFilterController.joinKeywords(rule.keywords));
                    }
                    boolean divider = position != usersEndRow - 1;
                    if (DialogObject.isUserDialog(rule.peerId)) {
                        TLRPC.User user = getMessagesController().getUser(rule.peerId);
                        if (user == null) {
                            TLRPC.TL_user placeholder = new TLRPC.TL_user();
                            placeholder.id = rule.peerId;
                            placeholder.first_name = !TextUtils.isEmpty(rule.cachedName) ? rule.cachedName : ("ID " + rule.peerId);
                            user = placeholder;
                        }
                        userCell.setData(user, null, subtitle, divider);
                    } else {
                        TLRPC.Chat chat = getMessagesController().getChat(-rule.peerId);
                        if (chat != null) {
                            userCell.setData(chat, null, subtitle, divider);
                        } else {
                            TLRPC.TL_user placeholder = new TLRPC.TL_user();
                            placeholder.id = rule.peerId;
                            placeholder.first_name = !TextUtils.isEmpty(rule.cachedName) ? rule.cachedName : ("Chat " + (-rule.peerId));
                            userCell.setData(placeholder, null, subtitle, divider);
                        }
                    }
                    break;
                }
                case 1: {
                    TextInfoPrivacyCell privacyCell = (TextInfoPrivacyCell) holder.itemView;
                    if (position == globalInfoRow) {
                        privacyCell.setFixedSize(0);
                        privacyCell.setText(LocaleController.getString(R.string.MessageFilterGlobalBotsOnlyInfo));
                    } else if (position == showMentionsInfoRow) {
                        privacyCell.setFixedSize(0);
                        privacyCell.setText(LocaleController.getString(R.string.MessageFilterShowMentionsInfo));
                    } else if (position == usersInfoRow) {
                        privacyCell.setFixedSize(0);
                        privacyCell.setText(LocaleController.getString(rules.isEmpty() ? R.string.MessageFilterNone : R.string.MessageFilterUsersInfo));
                    }
                    break;
                }
                case 2: {
                    ManageChatTextCell actionCell = (ManageChatTextCell) holder.itemView;
                    actionCell.setColors(Theme.key_windowBackgroundWhiteBlueIcon, Theme.key_windowBackgroundWhiteBlueButton);
                    actionCell.setText(LocaleController.getString(R.string.MessageFilterAddUser), null, R.drawable.msg_contact_add, true);
                    break;
                }
                case 3: {
                    HeaderCell headerCell = (HeaderCell) holder.itemView;
                    headerCell.setText(LocaleController.getString(R.string.MessageFilterUsersHeader));
                    break;
                }
                case 4: {
                    TextCell textCell = (TextCell) holder.itemView;
                    textCell.setText(LocaleController.getString(R.string.MessageFilterClearAll), false);
                    break;
                }
                case 5: {
                    TextSettingsCell settingsCell = (TextSettingsCell) holder.itemView;
                    ArrayList<String> kw = controller.getGlobalKeywords();
                    String val = kw.isEmpty()
                            ? LocaleController.getString(R.string.MessageFilterGlobalKeywordsEmpty)
                            : String.valueOf(kw.size());
                    settingsCell.setTextAndValue(LocaleController.getString(R.string.MessageFilterGlobalKeywords), val, true);
                    break;
                }
                case 6: {
                    TextCheckCell checkCell = (TextCheckCell) holder.itemView;
                    if (position == showMentionsRow) {
                        checkCell.setTextAndCheck(LocaleController.getString(R.string.MessageFilterShowMentions), controller.isShowMentionsFromFiltered(), false);
                    } else {
                        checkCell.setTextAndCheck(LocaleController.getString(R.string.MessageFilterGlobalBotsOnly), controller.isGlobalBotsOnly(), false);
                    }
                    break;
                }
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (position == addUserRow) {
                return 2;
            } else if (position == globalKeywordsRow) {
                return 5;
            } else if (position == globalBotsOnlyRow || position == showMentionsRow) {
                return 6;
            } else if (position == globalInfoRow || position == showMentionsInfoRow || position == usersInfoRow) {
                return 1;
            } else if (position == usersHeaderRow) {
                return 3;
            } else if (position == clearAllRow) {
                return 4;
            }
            return 0;
        }
    }

    @Override
    public ArrayList<ThemeDescription> getThemeDescriptions() {
        ArrayList<ThemeDescription> themeDescriptions = new ArrayList<>();
        themeDescriptions.add(new ThemeDescription(listView, ThemeDescription.FLAG_CELLBACKGROUNDCOLOR, new Class[]{ManageChatUserCell.class, ManageChatTextCell.class, HeaderCell.class, TextSettingsCell.class, TextCheckCell.class, TextCell.class}, null, null, null, Theme.key_windowBackgroundWhite));
        themeDescriptions.add(new ThemeDescription(fragmentView, ThemeDescription.FLAG_BACKGROUND, null, null, null, null, Theme.key_windowBackgroundGray));
        themeDescriptions.add(new ThemeDescription(listView, 0, new Class[]{ManageChatUserCell.class}, new String[]{"nameTextView"}, null, null, null, Theme.key_windowBackgroundWhiteBlackText));
        themeDescriptions.add(new ThemeDescription(listView, 0, new Class[]{ManageChatUserCell.class}, new String[]{"statusTextView"}, null, null, null, Theme.key_windowBackgroundWhiteGrayText));
        return themeDescriptions;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }
}
