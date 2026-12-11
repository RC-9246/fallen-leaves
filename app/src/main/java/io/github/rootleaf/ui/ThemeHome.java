package io.github.rootleaf.ui;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Themed home panels. The owner supplies readings, return summaries and actions. */
public final class ThemeHome extends LinearLayout {
    private static final int MATCH = LayoutParams.MATCH_PARENT, WRAP = LayoutParams.WRAP_CONTENT;
    private static final long WINDOW = 120_000L;

    private static final class Sample {
        final long time;
        final double primary, secondary;
        Sample(long time, double primary, double secondary) {
            this.time = time; this.primary = primary; this.secondary = secondary;
        }
        double value(boolean alternate) { return alternate ? secondary : primary; }
    }

    /** Bounded foreground view data. No Activity, View, timer or service is retained. */
    public static final class Readings {
        private final ArrayDeque<Sample> points = new ArrayDeque<>();
        private long selectedTime;
        private boolean alternate;
        public void add(long time, double primary, double secondary) {
            if (!points.isEmpty() && points.getLast().time > time) {
                points.clear();
                selectedTime = 0;
            }
            while (!points.isEmpty() && time - points.getFirst().time > WINDOW) points.removeFirst();
            if (points.isEmpty() || time - points.getLast().time >= 1000)
                points.addLast(new Sample(time, primary, secondary));
        }
        private Sample nearest(long at) {
            Sample best = null;
            for (Sample point : points)
                if (best == null || Math.abs(point.time - at) < Math.abs(best.time - at)) best = point;
            return best;
        }
    }

    private final Activity activity;
    private final ThemePack pack;
    private final Readings readings;
    private final boolean battery;
    private final String first, second;
    private final DateFormat clock = DateFormat.getTimeInstance(DateFormat.MEDIUM);
    private TextView mainValue, otherValue, status, detail, journal, cursorValue;
    private Button primaryMetric, secondaryMetric;
    private SlidingSelection metrics;
    private Plot plot;

    public ThemeHome(Activity activity, ThemePack pack, Readings readings, boolean battery,
                     String actionName, Runnable action, String moreName, Runnable more) {
        this(activity, pack, readings, battery, actionName, action, moreName, more, null);
    }

    public ThemeHome(Activity activity, ThemePack pack, Readings readings, boolean battery,
                     String actionName, Runnable action, String moreName, Runnable more, View returns) {
        super(activity);
        this.activity = activity; this.pack = pack; this.readings = readings; this.battery = battery;
        first = battery ? "当前电量" : "可用运存";
        second = battery ? "电池温度" : "内存压力";
        setOrientation(VERTICAL);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(title(), pack.titleSize, pack.ink, true);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, new LayoutParams(0, WRAP, 1));
        Button picker = button("主题包", () -> ThemePack.choose(activity));
        picker.setContentDescription("主题包，当前" + pack.design.label);
        header.addView(picker, new LayoutParams(WRAP, WRAP));
        addView(header);

        LinearLayout panel = panel(pack.design == ThemePack.Design.NATIVE ? pack.soft : pack.surface);
        switch (pack.design) {
            case RETURN_DIGEST:
                panel.setPadding(dp(16), dp(12), dp(16), dp(8));
                addLabel(panel, "最近测量", 14, pack.accent, true);
                if (returns != null) panel.addView(returns, new LayoutParams(MATCH, WRAP));
                break;
            case JOURNAL:
                mainValue = field(panel, first, 23);
                addLabel(panel, battery ? "最近充电记录" : "最近运存记录", 16, pack.accent, true);
                journal = addLabel(panel, "", 15, pack.ink, false);
                break;
            case INSTRUMENT:
                mainValue = field(panel, first, 28);
                otherValue = field(panel, second, 23);
                addPlot(panel, false);
                detail = addLabel(panel, "", 14, pack.muted, false);
                break;
            case HEALTH:
                mainValue = field(panel, first, 35);
                addPlot(panel, false);
                panel = panel(pack.surface);
                addLabel(panel, battery ? "养护状态" : "自动监控", 16, pack.accent, true);
                status = addLabel(panel, "", 17, pack.ink, false);
                break;
            case SETTINGS:
                mainValue = field(panel, battery ? "电池读数" : "运存读数", 18);
                status = addLabel(panel, "", 15, pack.muted, false);
                panel = panel(pack.surface);
                addLabel(panel, battery ? "电量与养护" : "监控与记录", 15, pack.accent, true);
                break;
            case STOCKS:
                metrics = new SlidingSelection(activity, pack.soft, pack.radius,
                        ColorStateList.valueOf((pack.accent & 0x00ffffff) | 0x28000000));
                primaryMetric = button(first, () -> setMetric(false));
                secondaryMetric = button(second, () -> setMetric(true));
                metrics.addOption(primaryMetric);
                metrics.addOption(secondaryMetric);
                panel.addView(metrics);
                cursorValue = addLabel(panel, "", 21, pack.ink, true);
                addPlot(panel, true);
                addLabel(panel, "最近两分钟 · 拖动曲线查看读数", 13, pack.muted, false);
                setMetric(readings.alternate);
                break;
            default:
                mainValue = field(panel, first, 34);
                status = addLabel(panel, "", 15, pack.ink, false);
        }
        LinearLayout links = new LinearLayout(activity);
        boolean stack = pack.design == ThemePack.Design.SETTINGS
                || getResources().getConfiguration().fontScale >= 1.4f
                || getResources().getConfiguration().screenWidthDp < 340;
        links.setOrientation(stack ? VERTICAL : HORIZONTAL);
        for (Button link : new Button[]{button(actionName, action), button(moreName, more)}) {
            if (pack.design == ThemePack.Design.SETTINGS) {
                if (links.getChildCount() > 0) {
                    View separator = new View(activity);
                    separator.setBackgroundColor(pack.rule);
                    links.addView(separator, new LayoutParams(MATCH, Math.max(1, dp(0.5f))));
                }
                link.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                link.setTextColor(pack.ink);
                link.setTextSize(16);
                Path path = new Path();
                path.moveTo(3, 2); path.lineTo(8, 7); path.lineTo(3, 12);
                ShapeDrawable arrow = new ShapeDrawable(new PathShape(path, 11, 14));
                arrow.getPaint().setStyle(Paint.Style.STROKE);
                arrow.getPaint().setStrokeWidth(1.6f);
                arrow.getPaint().setColor(pack.muted);
                arrow.setAutoMirrored(true);
                arrow.setBounds(0, 0, dp(11), dp(14));
                link.setCompoundDrawablesRelative(null, null, arrow, null);
            }
            links.addView(link, stack ? new LayoutParams(MATCH, WRAP) : new LayoutParams(0, WRAP, 1));
        }
        panel.addView(links);
    }
    private String title() {
        switch (pack.design) {
            case RETURN_DIGEST: return "切回摘要";
            case JOURNAL: return battery ? "充电手记" : "运存手记";
            case INSTRUMENT: return battery ? "电池仪表" : "运存仪表";
            case HEALTH: return "摘要";
            case SETTINGS: return battery ? "充电设置" : "运存设置";
            case STOCKS: return battery ? "电池趋势" : "运存趋势";
            default: return battery ? "电池概览" : "运存概览";
        }
    }
    private int dp(float raw) { return Math.round(raw * getResources().getDisplayMetrics().density); }
    private LinearLayout panel(int fill) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(VERTICAL);
        panel.setBackground(pack.shape(activity, fill, pack.design == ThemePack.Design.INSTRUMENT));
        panel.setPadding(dp(14), dp(10), dp(14), dp(10));
        LayoutParams lp = new LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(8);
        addView(panel, lp);
        return panel;
    }
    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(text); view.setTextSize(size); view.setTextColor(color);
        if (bold) view.setTypeface(pack.titleFace);
        view.setPadding(0, dp(2), 0, dp(2));
        return view;
    }
    private TextView addLabel(LinearLayout parent, String text, int size, int color, boolean bold) {
        TextView view = label(text, size, color, bold);
        parent.addView(view);
        return view;
    }
    private TextView field(LinearLayout parent, String name, int size) {
        addLabel(parent, name, 14, pack.accent, true);
        return addLabel(parent, "—", size, pack.ink, true);
    }
    private Button button(String text, Runnable callback) {
        Button button = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        button.setText(text); button.setAllCaps(false); button.setSingleLine(false);
        button.setTextSize(14); button.setTextColor(pack.accent); button.setMinHeight(dp(48));
        button.setMinWidth(0); button.setMinimumWidth(0); button.setPadding(dp(6), dp(3), dp(6), dp(3));
        button.setOnClickListener(v -> callback.run());
        return button;
    }
    public static void setTextIfChanged(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }
    private String number(double value, boolean alt) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "—";
        if (battery) return alt ? String.format(Locale.ROOT, "%.1f °C", value) : Math.round(value) + "%";
        return alt ? String.format(Locale.ROOT, "%.1f%%", value) : String.format(Locale.ROOT, "%.2f GiB", value);
    }
    public void update(double primary, double secondary, String state, String diagnostic, String event) {
        if (mainValue != null) setTextIfChanged(mainValue, number(primary, false));
        if (otherValue != null) setTextIfChanged(otherValue, number(secondary, true));
        setTextIfChanged(status, state); setTextIfChanged(detail, diagnostic);
        showJournalEvent(event);
        if (plot != null) plot.refresh();
    }
    public void showJournalEvent(String event) {
        if (journal == null) return;
        StringBuilder entries = new StringBuilder(event);
        java.util.Iterator<Sample> newest = readings.points.descendingIterator();
        long previous = Long.MAX_VALUE;
        int count = 0;
        while (newest.hasNext() && count < 3) {
            Sample sample = newest.next();
            if (count > 0 && previous - sample.time < 15_000) continue;
            if (entries.length() > 0) entries.append('\n');
            entries.append(clock.format(new Date(sample.time))).append("  ").append(first)
                    .append("  ").append(number(sample.primary, false));
            previous = sample.time; count++;
        }
        setTextIfChanged(journal, entries.length() == 0 ? "等待记录" : entries.toString());
    }
    private void setMetric(boolean alternate) {
        boolean changed = readings.alternate != alternate;
        readings.alternate = alternate;
        metrics.select(alternate ? 1 : 0);
        primaryMetric.setTypeface(alternate ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        secondaryMetric.setTypeface(alternate ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        primaryMetric.setTextColor(alternate ? pack.muted : pack.accent);
        secondaryMetric.setTextColor(alternate ? pack.accent : pack.muted);
        plot.refresh();
        if (changed) UiMotion.enter(plot, 0);
    }
    private void addPlot(LinearLayout parent, boolean interactive) {
        plot = new Plot(interactive);
        parent.addView(plot, new LayoutParams(MATCH, dp(interactive ? 96 : 48)));
    }

    /** The native seek bar provides touch, keyboard and accessibility range semantics. */
    private final class Plot extends SeekBar {
        final boolean interactive;
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path line = new Path();
        private final float[] segmentStarts = new float[2 * (1 + (int) (WINDOW / 1000))];
        private int startCount, chartWidth = -1, chartHeight;
        private Sample firstDrawn, lastDrawn, cursor;
        private boolean alternateDrawn, cursorAlternate;
        private double low, range;
        private float left, right, top, bottom;

        Plot(boolean interactive) {
            super(activity);
            this.interactive = interactive;
            setMax(120); setPadding(dp(6), 0, dp(6), 0);
            setFocusable(interactive);
            setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            if (!interactive) {
                setEnabled(false);
                setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            setOnSeekBarChangeListener(new OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar view) {}
                public void onStopTrackingTouch(SeekBar view) {}
                public void onProgressChanged(SeekBar view, int progress, boolean fromUser) {
                    if (!fromUser || readings.points.isEmpty()) return;
                    long begin = readings.points.getFirst().time;
                    long end = readings.points.getLast().time;
                    readings.selectedTime = progress == getMax() ? 0
                            : readings.nearest(begin + (end - begin) * progress / getMax()).time;
                    refresh();
                }
            });
        }
        private Sample selected() {
            if (readings.points.isEmpty()) return null;
            if (!interactive || readings.selectedTime == 0 || readings.selectedTime < readings.points.getFirst().time)
                return readings.points.getLast();
            return readings.nearest(readings.selectedTime);
        }
        void refresh() {
            if (interactive) {
                Sample point = selected();
                if (point != cursor || cursorAlternate != readings.alternate || getContentDescription() == null) {
                    cursor = point;
                    cursorAlternate = readings.alternate;
                    String description = point == null ? "等待前台采样" : clock.format(new Date(point.time))
                            + "  " + number(point.value(cursorAlternate), cursorAlternate);
                    setTextIfChanged(cursorValue, description);
                    setContentDescription((cursorAlternate ? second : first) + "趋势，" + description);
                }
                if (point != null) {
                    long start = readings.points.getFirst().time, span = readings.points.getLast().time - start;
                    if (span > 0) setProgress(Math.round((point.time-start)*getMax()/(float)span));
                }
            }
            postInvalidateOnAnimation();
        }
        private boolean step(int direction) {
            Sample here = selected();
            if (here == null) return false;
            Sample next = null;
            for (Sample candidate : readings.points) {
                if (direction > 0 && candidate.time > here.time) { next = candidate; break; }
                if (direction < 0 && candidate.time < here.time) next = candidate;
            }
            if (next == null) return false;
            readings.selectedTime = next == readings.points.getLast() ? 0 : next.time;
            refresh();
            return true;
        }
        @Override public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
            if (interactive && keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return step(-1);
            if (interactive && keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return step(1);
            return super.onKeyDown(keyCode, event);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if (!interactive) return;
            if (Build.VERSION.SDK_INT == 23) {
                // Marshmallow can clear a pooled RangeInfo when sending it to an accessibility service.
                info.setRangeInfo(null);
                if (cursor != null) {
                    String position;
                    if (cursor == readings.points.peekLast()) position = "最新采样";
                    else if (cursor == readings.points.peekFirst()) position = "最早采样";
                    else position = "位置 " + Math.round(100f * getProgress() / getMax()) + "%";
                    info.setContentDescription(getContentDescription() + "，" + position);
                }
            } else if (info.getRangeInfo() == null) {
                info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                        AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, getMax(), getProgress()));
            }
        }
        @Override public boolean performAccessibilityAction(int action, android.os.Bundle args) {
            if (interactive && action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
            if (interactive && action == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
            return super.performAccessibilityAction(action, args);
        }
        private float x(Sample p) {
            long span = Math.max(1, lastDrawn.time - firstDrawn.time);
            return left + (right - left) * (p.time - firstDrawn.time) / span;
        }

        private float y(double value) {
            return bottom - (bottom - top) * (float) ((value - low) / range);
        }

        // A cursor move reuses the same path. Samples are immutable and ordered by time.
        private void updatePath(Sample first, Sample last, boolean alternate) {
            firstDrawn = first;
            lastDrawn = last;
            alternateDrawn = alternate;
            chartWidth = getWidth();
            chartHeight = getHeight();
            left = getPaddingLeft();
            right = chartWidth - getPaddingRight();
            top = dp(7);
            bottom = chartHeight - dp(7);
            line.rewind();
            startCount = 0;
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            for (Sample p : readings.points) {
                double v = p.value(alternate);
                if (Double.isNaN(v) || Double.isInfinite(v)) continue;
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            if (first == null || min > max || right <= left || bottom <= top) return;
            double padding = Math.max((max - min) * 0.1, battery || alternate ? 0.5 : 0.063);
            low = min - padding;
            range = max + padding - low;
            long previous = 0;
            for (Sample p : readings.points) {
                double v = p.value(alternate);
                if (Double.isNaN(v) || Double.isInfinite(v)) { previous = 0; continue; }
                float px = x(p), py = y(v);
                if (previous != 0 && p.time - previous <= (battery ? 25_000 : 3_000)) line.lineTo(px, py);
                else {
                    line.moveTo(px, py);
                    segmentStarts[startCount++] = px;
                    segmentStarts[startCount++] = py;
                }
                previous = p.time;
            }
        }

        @Override protected synchronized void onDraw(Canvas canvas) {
            Sample first = readings.points.peekFirst(), last = readings.points.peekLast();
            boolean alternate = interactive && readings.alternate;
            if (firstDrawn != first || lastDrawn != last || alternateDrawn != alternate
                    || chartWidth != getWidth() || chartHeight != getHeight()) updatePath(first, last, alternate);
            if (startCount == 0) return;
            pen.setColor(pack.rule);
            pen.setStrokeWidth(dp(1));
            canvas.drawLine(left, bottom, right, bottom, pen);
            if (interactive) canvas.drawLine(left, top, right, top, pen);
            pen.setColor(pack.accent);
            pen.setStrokeWidth(dp(2));
            pen.setStyle(Paint.Style.STROKE);
            canvas.drawPath(line, pen);
            pen.setStyle(Paint.Style.FILL);
            for (int i = 0; i < startCount; i += 2)
                canvas.drawCircle(segmentStarts[i], segmentStarts[i + 1], dp(2), pen);
            Sample marked = interactive ? cursor : last;
            if (marked == null) return;
            double value = marked.value(alternate);
            if (Double.isNaN(value) || Double.isInfinite(value)) return;
            float px = x(marked);
            if (interactive) {
                pen.setStrokeWidth(dp(1));
                canvas.drawLine(px, top, px, bottom, pen);
            }
            canvas.drawCircle(px, y(value), dp(3), pen);
        }
    }
}
