package com.retrozcube.prizora;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;

import java.util.List;

/**
 * In-app preview of a spreadsheet Prizora just made (0.11.12), so
 * the user can look at the cells before anything lands in
 * Downloads. MainActivity hands over the same sheets the .xlsx is
 * written from (OfficeExportCore.sheetsOf), so what is previewed is
 * what would be saved. Nothing is written anywhere by previewing.
 *
 * Save and Share finish with a result naming the action, and
 * MainActivity runs the same save/share the chat buttons run --
 * exactly the PDF preview's arrangement.
 */
public class SpreadsheetPreviewActivity extends Activity {

    static final String EXTRA_ACTION =
            "com.retrozcube.prizora.SPREADSHEET_ACTION";
    static final String ACTION_SAVE = "save";
    static final String ACTION_SHARE = "share";

    private static final int BACKGROUND = Color.rgb(0x0B, 0x0B, 0x12);
    private static final int BAR = Color.rgb(0x15, 0x15, 0x20);
    private static final int SURFACE = Color.rgb(0x1E, 0x1E, 0x30);
    private static final int VIOLET = Color.rgb(0x7C, 0x5C, 0xFF);
    private static final int HEADER_BG = Color.rgb(0x6D, 0x4C, 0xF5);
    private static final int ROW_ALT = Color.rgb(0x16, 0x16, 0x24);
    private static final int LINE = Color.rgb(0x2A, 0x2A, 0x3D);
    private static final int TEXT = Color.rgb(0xF2, 0xF1, 0xFA);
    private static final int MUTED = Color.rgb(0xA7, 0xA5, 0xC2);

    /**
     * Hand-off from MainActivity, same pattern as the PDF preview:
     * the sheets are already in memory, never an Intent extra.
     * Taken and cleared in onCreate.
     */
    private static List<OfficeExportCore.Sheet> pendingSheets;
    private static String pendingTitle;

    static void setPending(List<OfficeExportCore.Sheet> sheets,
                           String title) {
        pendingSheets = sheets;
        pendingTitle = title;
    }

    static void clearPending() {
        pendingSheets = null;
        pendingTitle = null;
    }

    private List<OfficeExportCore.Sheet> sheets;
    private int sheetIndex;
    private LinearLayout tabs;
    private Button saveButton;
    private Button shareButton;
    private HorizontalScrollView hScroll;
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sheets = pendingSheets;
        String title = pendingTitle;
        pendingSheets = null;
        pendingTitle = null;
        setContentView(buildLayout(
                title == null || title.length() == 0
                        ? "Spreadsheet preview" : title));
        if (sheets == null || sheets.isEmpty()) {
            statusView.setText("This preview is no longer loaded.\n"
                    + "Go back and tap Preview again.");
            statusView.setVisibility(View.VISIBLE);
            saveButton.setEnabled(false);
            shareButton.setEnabled(false);
            saveButton.setAlpha(0.35f);
            shareButton.setAlpha(0.35f);
            return;
        }
        buildTabs();
        showSheet(0);
    }

    private View buildLayout(String title) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(BAR);
        top.setPadding(dp(4), dp(4), dp(12), dp(4));

        Button back = new Button(this);
        back.setText("\u2039");
        back.setTextColor(TEXT);
        back.setTextSize(24);
        back.setAllCaps(false);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setMinWidth(dp(52));
        back.setMinHeight(dp(52));
        back.setContentDescription("Back to chat");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(back);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(TEXT);
        titleView.setTextSize(16);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(titleView);
        root.addView(top);

        // Sheet tabs, only when there is more than one sheet.
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackgroundColor(BAR);
        tabs.setPadding(dp(8), 0, dp(8), dp(6));
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setBackgroundColor(BAR);
        tabScroll.addView(tabs);
        tabScroll.setVisibility(View.GONE);
        tabs.setTag(tabScroll);
        root.addView(tabScroll);

        ScrollView vScroll = new ScrollView(this);
        vScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        hScroll = new HorizontalScrollView(this);
        vScroll.addView(hScroll);
        root.addView(vScroll);

        statusView = new TextView(this);
        statusView.setTextColor(MUTED);
        statusView.setTextSize(15);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(dp(28), dp(28), dp(28), dp(28));
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setBackgroundColor(BAR);
        bottom.setPadding(dp(8), dp(4), dp(8), dp(8));
        saveButton = barButton("Save as spreadsheet", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        finishWith(ACTION_SAVE);
                    }
                });
        shareButton = barButton("Share", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        finishWith(ACTION_SHARE);
                    }
                });
        bottom.addView(saveButton);
        bottom.addView(shareButton);
        root.addView(bottom);
        return root;
    }

    private Button barButton(String text, boolean primary,
                             View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(primary ? Color.WHITE : TEXT);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setBackgroundColor(primary ? VIOLET : SURFACE);
        button.setMinHeight(dp(52));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(4), dp(4), dp(4), dp(4));
        button.setLayoutParams(params);
        button.setOnClickListener(onClick);
        return button;
    }

    private void finishWith(String action) {
        if (sheets == null || sheets.isEmpty()) return;
        Intent result = new Intent();
        result.putExtra(EXTRA_ACTION, action);
        setResult(RESULT_OK, result);
        finish();
    }

    private void buildTabs() {
        if (sheets.size() < 2) return;
        ((View) tabs.getTag()).setVisibility(View.VISIBLE);
        tabs.removeAllViews();
        for (int i = 0; i < sheets.size(); i++) {
            final int index = i;
            Button tab = new Button(this);
            tab.setText(sheets.get(i).name);
            tab.setTextSize(13);
            tab.setAllCaps(false);
            tab.setMinHeight(dp(48));
            tab.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showSheet(index);
                }
            });
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(dp(3), 0, dp(3), 0);
            tab.setLayoutParams(params);
            tabs.addView(tab);
        }
    }

    private void showSheet(int index) {
        if (sheets == null || index < 0 || index >= sheets.size()) return;
        sheetIndex = index;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            Button tab = (Button) tabs.getChildAt(i);
            boolean on = i == sheetIndex;
            tab.setBackgroundColor(on ? VIOLET : SURFACE);
            tab.setTextColor(on ? Color.WHITE : MUTED);
        }
        OfficeExportCore.Sheet sheet = sheets.get(index);
        int cols = 1;
        for (List<String> row : sheet.rows) {
            cols = Math.max(cols, row.size());
        }
        /* One TextView per cell, so a huge sheet is capped for
           preview (audit 0.99.4): the saved file keeps every row,
           the preview says plainly that it is showing the start. */
        int shownRows = Math.min(sheet.rows.size(), 300);
        int shownCols = Math.min(cols, 30);
        TableLayout table = new TableLayout(this);
        table.setPadding(dp(10), dp(10), dp(10), dp(16));
        for (int r = 0; r < shownRows; r++) {
            TableRow row = new TableRow(this);
            for (int c = 0; c < shownCols; c++) {
                String text = c < sheet.rows.get(r).size()
                        ? sheet.rows.get(r).get(c) : "";
                TextView cell = new TextView(this);
                cell.setText(text.length() > 500
                        ? text.substring(0, 500) + "\u2026" : text);
                cell.setTextSize(13.5f);
                cell.setPadding(dp(10), dp(8), dp(10), dp(8));
                cell.setMaxWidth(dp(240));
                if (r == 0) {
                    cell.setTextColor(Color.WHITE);
                    cell.setTypeface(Typeface.DEFAULT_BOLD);
                    cell.setBackgroundColor(HEADER_BG);
                } else {
                    cell.setTextColor(TEXT);
                    cell.setBackgroundColor(
                            r % 2 == 0 ? ROW_ALT : BACKGROUND);
                }
                TableRow.LayoutParams params =
                        new TableRow.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.MATCH_PARENT);
                params.setMargins(0, 0, dp(1), dp(1));
                cell.setLayoutParams(params);
                row.addView(cell);
            }
            table.addView(row);
        }
        if (shownRows < sheet.rows.size() || shownCols < cols) {
            TableRow note = new TableRow(this);
            TextView noteCell = new TextView(this);
            noteCell.setText("Preview shows the first " + shownRows
                    + " of " + sheet.rows.size() + " rows"
                    + (shownCols < cols
                        ? " and " + shownCols + " of " + cols + " columns"
                        : "")
                    + ". The saved file has everything.");
            noteCell.setTextColor(MUTED);
            noteCell.setTextSize(13);
            noteCell.setPadding(dp(10), dp(12), dp(10), dp(12));
            note.addView(noteCell);
            table.addView(note);
        }
        hScroll.removeAllViews();
        hScroll.addView(table);
        hScroll.scrollTo(0, 0);
    }

    private int dp(int value) {
        return Math.round(value
                * getResources().getDisplayMetrics().density);
    }
}
