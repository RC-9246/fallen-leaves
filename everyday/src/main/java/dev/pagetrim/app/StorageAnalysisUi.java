package dev.pagetrim.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import dev.pagetrim.everyday.R;
import java.util.List;

final class StorageAnalysisUi {
  private static int color(StorageBreakdown.Type type) {
    switch (type) {
      case IMAGE:
        return 0xFF428A6E;
      case VIDEO:
        return 0xFF5381B4;
      case AUDIO:
        return 0xFF9077B3;
      case DOCUMENT:
        return 0xFFC18A48;
      case ARCHIVE:
        return 0xFFBD7568;
      default:
        return 0xFF81908E;
    }
  }

  private static String percent(long part, long total) {
    long tenths = Math.round(1000d * part / total);
    if (part > 0 && tenths == 0) return "<0.1%";
    return tenths % 10 == 0 ? tenths / 10 + "%" : tenths / 10 + "." + tenths % 10 + "%";
  }

  private static boolean hasChart(StorageBreakdown usage) {
    return usage.knownBytes > 0 && !usage.overflow;
  }

  private static String measured(StorageBreakdown usage) {
    if (usage.overflow) return "超出统计范围";
    if (usage.files > 0 && usage.unknownSizes == usage.files) return "大小未知";
    return ByteSize.binary(usage.knownBytes);
  }

  private static String when(Context context, long ms) {
    return DateUtils.formatDateTime(
        context,
        ms,
        DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH);
  }

  static void home(EverydayStyle ui, LinearLayout card, Uri source, FolderAnalysis.Report report) {
    card.removeAllViews();
    LinearLayout row = new LinearLayout(ui.context);
    row.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout text = ui.column();
    String name = "选择文件夹分析";
    if (source != null) {
      String path = FolderAnalysis.folderPath(source);
      name = path.substring(path.lastIndexOf('/') + 1);
    }
    text.addView(ui.text(name, 17, ui.ink, true));
    String subtitle = "查看照片、视频、文档等各占多少空间。";
    String footer = "";
    if (report != null) {
      StorageBreakdown usage = report.usage;
      if (hasChart(usage)) {
        StorageBreakdown.Type top = usage.present().get(0);
        subtitle = "占用最多的是" + top.label + "（" + percent(usage.bytes(top), usage.knownBytes) + "）";
      } else if (usage.files == 0 && !report.partial) subtitle = "这个文件夹是空的";
      else subtitle = "已读到 " + usage.files + " 个文件";
      footer =
          measured(usage)
              + " · "
              + when(ui.context, report.at)
              + " 统计"
              + (report.partial || usage.unknownSizes > 0 ? " · 部分结果" : "");
    }
    card.setContentDescription(
        "存储分析，" + name + "。" + subtitle + (footer.isEmpty() ? "" : "。" + footer));
    text.addView(ui.text(subtitle, 14, ui.quiet, false), ui.block(4));
    row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
    row.addView(
        ui.icon(R.drawable.mark_arrow, ui.quiet),
        new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)));
    card.addView(row, ui.block(0));
    if (report != null) {
      addChart(ui, card, report.usage);
      card.addView(ui.text(footer, 13, ui.quiet, false), ui.block(7));
    }
  }

  static void overview(EverydayStyle ui, LinearLayout parent, FolderAnalysis.Report report) {
    LinearLayout card = ui.column();
    card.setBackground(ui.shape(ui.surface, 21));
    ui.pad(card, 17, 15, 17, 15);
    card.addView(ui.text("已统计的文件", 14, ui.quiet, true));
    StorageBreakdown usage = report.usage;
    TextView size = ui.text("", 33, ui.ink, true);
    EverydayStyle.amount(size, measured(usage));
    card.addView(size, ui.block(4));
    addChart(ui, card, usage);
    card.addView(
        ui.text(usage.files + " 个文件 · " + when(ui.context, report.at) + " 统计", 13, ui.quiet, false),
        ui.block(8));
    if (report.partial || usage.unknownSizes > 0) {
      String note =
          (report.partial ? "仅统计了能读到的部分。" : "")
              + (usage.unknownSizes > 0 ? "有 " + usage.unknownSizes + " 个文件大小未知，未计入占比。" : "");
      card.addView(ui.text(note, 14, ui.quiet, false), ui.block(7));
    }
    parent.addView(card, ui.block(12));
  }

  static void details(EverydayStyle ui, LinearLayout parent, FolderAnalysis.Report report) {
    StorageBreakdown usage = report.usage;
    if (usage.files == 0) {
      parent.addView(
          ui.text(report.partial ? "这次未读到文件，可以重新分析或选择子文件夹。" : "这个文件夹里还没有文件。", 15, ui.quiet, false),
          ui.block(16));
      return;
    }
    LinearLayout types = section(ui, parent, "文件类型占用");
    for (StorageBreakdown.Type type : usage.present()) {
      if (types.getChildCount() > 0) ui.divider(types);
      LinearLayout row = new LinearLayout(ui.context);
      row.setGravity(Gravity.CENTER_VERTICAL);
      ui.pad(row, 16, 11, 16, 11);
      View dot = new View(ui.context);
      dot.setBackground(ui.shape(color(type), 5));
      dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      row.addView(dot, new LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)));
      LinearLayout labels = ui.column();
      ui.pad(labels, 11, 0, 0, 0);
      labels.addView(ui.text(type.label, 16, ui.ink, true));
      long bytes = usage.bytes(type);
      int missing = usage.unknown(type), count = usage.count(type);
      String amount = missing == count ? "大小未知" : ByteSize.binary(bytes);
      String share =
          hasChart(usage) && missing < count ? " · " + percent(bytes, usage.knownBytes) : "";
      String info = amount + share + " · " + count + " 个文件";
      if (missing > 0 && missing < count) info += "（" + missing + " 个大小未知）";
      labels.addView(ui.text(info, 14, ui.quiet, false), ui.block(3));
      row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
      types.addView(row, ui.block(0));
    }
    if (!report.largest.isEmpty()) {
      LinearLayout largest = section(ui, parent, "占用最大的文件");
      for (FolderAnalysis.Largest file : report.largest) {
        if (largest.getChildCount() > 0) ui.divider(largest);
        LinearLayout row = ui.column();
        ui.pad(row, 16, 11, 16, 11);
        row.addView(ui.text(file.path, 15, ui.ink, true));
        row.addView(ui.text(ByteSize.binary(file.bytes), 14, ui.quiet, false), ui.block(3));
        largest.addView(row, ui.block(0));
      }
    }
  }

  private static LinearLayout section(EverydayStyle ui, LinearLayout parent, String title) {
    TextView heading = ui.text(title, 20, ui.ink, true);
    ui.heading(heading);
    parent.addView(heading, ui.block(20));
    LinearLayout group = ui.column();
    group.setBackground(ui.shape(ui.surface, 19));
    parent.addView(group, ui.block(8));
    return group;
  }

  private static void addChart(EverydayStyle ui, LinearLayout parent, StorageBreakdown usage) {
    if (!hasChart(usage)) return;
    List<StorageBreakdown.Type> order = usage.present();
    View bar =
        new View(ui.context) {
          private final Paint paint = new Paint();

          @Override
          protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int save = canvas.save();
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL)
              canvas.scale(-1, 1, getWidth() / 2f, 0);
            long sum = 0;
            int left = 0;
            for (StorageBreakdown.Type type : order) {
              sum += usage.bytes(type);
              int right = (int) Math.round(getWidth() * ((double) sum / usage.knownBytes));
              paint.setColor(color(type));
              canvas.drawRect(left, 0, right, getHeight(), paint);
              left = right;
            }
            canvas.restoreToCount(save);
          }
        };
    bar.setBackground(ui.shape(ui.line, 6));
    bar.setClipToOutline(true);
    bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ui.dp(10));
    p.topMargin = ui.dp(10);
    parent.addView(bar, p);
  }

  private StorageAnalysisUi() {}
}
