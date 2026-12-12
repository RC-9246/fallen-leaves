package dev.pagetrim.app;

import java.util.HashSet;
import java.util.Set;

public final class ToolCatalogTest {
  public static void main(String[] args) {
    Set<String> labels = new HashSet<>();
    for (ToolCatalog tool : ToolCatalog.values()) {
      assert labels.add(tool.title);
      assert ToolCatalog.results(tool.title).get(0) == tool;
      assert ToolCatalog.named(tool.name()) == tool;
      assert !tool.path.isEmpty();
    }
    assert ToolCatalog.named("UNKNOWN") == null;
    assert ToolCatalog.named("") == null;
    assert ToolCatalog.named(null) == null;
    assert ToolCatalog.results("   ").size() == labels.size();
    assert ToolCatalog.results("从未存在的工具").isEmpty();
    assert ToolCatalog.results("  ＡpK  ").get(0) == ToolCatalog.ARCHIVE;
    assert ToolCatalog.results("缓存 回涨").get(0) == ToolCatalog.REBOUND;
    assert ToolCatalog.results("周报").contains(ToolCatalog.TREND);
    assert ToolCatalog.results("通知 统计").get(0) == ToolCatalog.RANK;
    assert ToolCatalog.results("照片").contains(ToolCatalog.SIMILAR);
    assert ToolCatalog.results("清除缓存").contains(ToolCatalog.CACHE);
    assert ToolCatalog.results("回收站").get(0) == ToolCatalog.RECOVER;
    assert ToolCatalog.results("找回 照片").get(0) == ToolCatalog.RECOVER;
    assert ToolCatalog.results("大视频").get(0) == ToolCatalog.BIG_VIDEO;
    assert ToolCatalog.results("留最早").get(0) == ToolCatalog.DUPLICATES;
    assert ToolCatalog.results("按天查看").get(0) == ToolCatalog.TREND;
    assert ToolCatalog.results("恢复记录").get(0) == ToolCatalog.FILE_LOG;
    assert ToolCatalog.results("白名单").contains(ToolCatalog.PROTECT);
    assert ToolCatalog.results("CSV").get(0) == ToolCatalog.TREND;
    assert ToolCatalog.results("", ToolCatalog.FILE_LOG).get(0) == ToolCatalog.FILE_LOG;
    assert ToolCatalog.results("", ToolCatalog.FILE_LOG).size() == labels.size();
    assert !ToolCatalog.results("通知", ToolCatalog.FILE_LOG).contains(ToolCatalog.FILE_LOG);
    assert ToolCatalog.results("只看已选").get(0) == ToolCatalog.SCOPE;
    assert ToolCatalog.results("昨天 通知").get(0) == ToolCatalog.RANK;
    System.out.println(
        "Tool catalog titles, stable pin keys, lookup aliases and empty states passed for "
            + labels.size()
            + " tools.");
  }
}
