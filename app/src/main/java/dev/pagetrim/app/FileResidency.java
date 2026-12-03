package dev.pagetrim.app;

import java.io.IOException;

/** Verified read-only receipts shared by the document and backing-file pickers. */
final class FileResidency {
  private FileResidency() {}

  static String render(String name, long size, FilePageRange range, boolean detailed, long[] fields)
      throws IOException {
    if (fields == null || fields.length != 16) throw new IOException("驻留分布回执不完整。");
    long start = fields[0], span = fields[1], page = fields[2];
    if (page <= 0 || page > 1048576 || (page & (page - 1)) != 0 || start < 0 || span <= 0
        || start != range.start - range.start % page || range.start >= size
        || span != range.start - start + Math.min(size - range.start, range.length))
      throw new IOException("无法核对文件区间和页大小。");
    long pages = (span + page - 1) / page;
    long width = (pages + 7) / 8 * page;
    StringBuilder result = new StringBuilder(name).append("\n").append(range.requested())
        .append("。驻留按系统页统计，含区间边缘页。\n下表为各段的驻留页数 / 总页数。");
    for (int i = 0; i < 8; i++) {
      long offset = i * width, resident = fields[8 + i];
      if (offset >= span) {
        if (resident != -1) throw new IOException("驻留分布超出所选区间。");
        continue;
      }
      long bytes = Math.min(width, span - offset), count = (bytes + page - 1) / page;
      if (resident < 0 || resident > count) throw new IOException("区间驻留页数无效。");
      result.append("\n").append((start + offset) / 1024).append(" KiB 起 · ")
          .append(resident).append(" / ").append(count).append(" 页（")
          .append(resident * 100 / count).append("%）");
    }
    boolean hasDetails = fields[3] >= 0;
    for (int i = 3; i < 8; i++) {
      if (hasDetails ? fields[i] < 0 : fields[i] != -1)
        throw new IOException("文件缓存明细不完整。");
    }
    if (hasDetails && !detailed) throw new IOException("收到未请求的缓存明细。");
    if (detailed) {
      if (!hasDetails) {
        result.append("\n内核、文件权限或系统调用过滤器未提供 cachestat 明细。");
      } else {
        result.append("\ncachestat 单独采样（页）：驻留 ").append(fields[3])
            .append("，脏页 ").append(fields[4]).append("，正在回写 ").append(fields[5])
            .append("，已逐出 ").append(fields[6]).append("，其中近期逐出 ").append(fields[7]).append("。");
      }
    }
    return result.append("\n此次只读采样。驻留分布随并发访问变化，无法据此判断哪些页很少使用。").toString();
  }
}
