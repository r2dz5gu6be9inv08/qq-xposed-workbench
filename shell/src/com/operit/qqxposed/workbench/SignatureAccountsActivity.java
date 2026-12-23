package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 历史个签 · QQ 列表页：输入 QQ 号 → 提交抓取 → 点条目进详情（个签 + 点赞 + 评论）。 */
public class SignatureAccountsActivity extends ThemedActivity {

    private static final String PREF_PLUGIN = "plugin_signature-history";

    private EditText uinInput;
    private LinearLayout accountList;
    private TextView accountEmpty;

    private final List<String> accounts = new ArrayList<String>();
    private String selfUin = "";
    private final Handler handler = new Handler();
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            // 数据没变就不重建，否则长按会被打断
            if (!dataStamp().equals(stamp)) buildList();
            handler.postDelayed(this, 2000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sign_accounts);
        uinInput = findViewById(R.id.uinInput);
        uinInput.setBackground(ThemeTint.fieldBackground(this, ThemeManager.palette(this)));
        accountList = findViewById(R.id.accountList);
        accountEmpty = findViewById(R.id.accountEmpty);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        findViewById(R.id.fetchBtn).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submit(); }
        });
        uinInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit();
                    return true;
                }
                return false;
            }
        });

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
        handler.postDelayed(poll, 2000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
    }

    private void load() {
        accounts.clear();
        accounts.addAll(SignStore.accounts(this));
        selfUin = SignStore.selfUin(this);
        if (accounts.isEmpty() && !selfUin.isEmpty()) {
            accounts.add(selfUin);
            SignStore.saveAccounts(this, accounts);
        }
        buildList();
    }

    private String stamp = "";

    private String dataStamp() {
        StringBuilder sb = new StringBuilder();
        java.io.File[] fs = SignStore.dataDir(this).listFiles();
        if (fs != null) for (java.io.File f : fs) sb.append(f.getName()).append(f.lastModified()).append(f.length());
        return sb.toString();
    }

    private void buildList() {
        stamp = dataStamp();
        selfUin = SignStore.selfUin(this);
        accountList.removeAllViews();
        accountEmpty.setVisibility(accounts.isEmpty() ? View.VISIBLE : View.GONE);
        LayoutInflater inf = LayoutInflater.from(this);
        for (final String uin : accounts) {
            View row = inf.inflate(R.layout.item_account, accountList, false);
            TextView tvUin = row.findViewById(R.id.accountUin);
            TextView tvSub = row.findViewById(R.id.accountSub);

            JSONObject data = SignStore.readUin(this, uin);
            int count = SignStore.count(data);
            tvUin.setText(uin.equals(selfUin) ? getString(R.string.accounts_self, uin) : uin);
            tvSub.setText(count > 0 ? getString(R.string.accounts_count, count) : getString(R.string.accounts_no_data));
            ThemeTint.apply(row, ThemeManager.palette(this));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent i = new Intent(SignatureAccountsActivity.this, SignHistoryActivity.class);
                    i.putExtra("uin", uin);
                    startActivity(i);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    ActionSheet.show(SignatureAccountsActivity.this, uin,
                            ActionSheet.Item.of(getString(R.string.act_refetch), new Runnable() {
                                @Override public void run() { requestFetch(uin); }
                            }),
                            ActionSheet.Item.danger(getString(R.string.act_delete), new Runnable() {
                                @Override public void run() { confirmRemove(uin); }
                            }));
                    return true;
                }
            });
            accountList.addView(row);
        }
    }

    private void submit() {
        String uin = uinInput.getText().toString().trim();
        if (!uin.matches("\\d{5,12}")) {
            toast(getString(R.string.accounts_bad_uin));
            return;
        }
        if (!accounts.contains(uin)) {
            accounts.add(uin);
            SignStore.saveAccounts(this, accounts);
        }
        uinInput.setText("");
        requestFetch(uin);
        buildList();
    }

    private void requestFetch(String uin) {
        SharedPreferences p = getSharedPreferences(PREF_PLUGIN, MODE_PRIVATE);
        p.edit()
                .putString("_act_target_uin", uin)
                .putString("_act_fetch_uin", String.valueOf(System.currentTimeMillis()))
                .apply();
        toast(getString(R.string.accounts_submitted, uin));
    }

    private void confirmRemove(final String uin) {
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.accounts_remove_title)
                .setMessage(getString(R.string.accounts_remove_msg, uin))
                .setPositiveButton(R.string.accounts_remove_ok, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        accounts.remove(uin);
                        SignStore.saveAccounts(SignatureAccountsActivity.this, accounts);
                        buildList();
                    }
                })
                .setNegativeButton(R.string.act_cancel, null)
                .show();
        ThemeTint.tintDialog(dlg, this);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}