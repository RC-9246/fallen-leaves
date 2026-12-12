package dev.pagetrim.app;

import java.util.ArrayList;
import java.util.List;

/** Stable preference identifiers. Neither query text nor search history is written to disk. */
enum ToolCatalog {
  SCOPE("清理范围", "运行内存", "跳过 预选 后台 只看已选 搜索应用 高级选项 智能清理 推荐 自选 清理内存 内存清理"),
  TREND("运存趋势", "运行内存", "内存 运行内存 切换前后 本周回顾 周报 统计 读数 导出 csv ram 内存曲线 内存趋势 读数对比 对比读数 按天查看 每天 最高 最低"),
  LOG("清理记录", "运行内存", "内存 运行内存 上次 历史"),
  OVERVIEW("存储分析", "存储清理", "占用 文件夹 分类 空间 容量"),
  TEMP("检查临时文件", "存储清理", "临时目录 垃圾 缓存 预选"),
  FILES("大文件", "存储清理 › 文件整理", "搜索 目录 查找文件 文件夹 路径 筛选 视频 大视频 大照片"),
  DUPLICATES("重复文件", "存储清理 › 文件整理", "推荐勾选 留最新 留最早 副本 相同 去重 查重 重复照片 重复图片 文件去重"),
  GOAL("目标清理", "存储清理 › 文件整理", "空间不足 腾空间 释放空间 不够 满了"),
  ARCHIVE("旧安装包与压缩包", "存储清理 › 文件整理", "apk zip rar 下载 安装文件"),
  RECOVER("相册回收站", "存储清理", "撤销 恢复 找回 图片 照片 视频 误删 最近删除 到期 回收站"),
  ALBUM("截图", "存储清理 › 相册整理", "截屏 图片 照片 相册 回收站"),
  VIDEO("录屏", "存储清理 › 相册整理", "录制 视频 回收站"),
  SIMILAR("相似照片", "存储清理 › 相册整理", "相似图片 照片去重 连拍 重复照片 回收站"),
  PROTECT("保护清单", "存储清理 › 文件整理", "保留 排除 跳过 白名单 防误删 文件夹"),
  CACHE("应用缓存与占用", "存储清理", "清除缓存 清理缓存 缓存清理 空间 应用大小"),
  STORAGE("空间管理", "存储清理", "设备 系统 存储空间"),
  NOTICES("通知整理", "应用整理", "通知管理 消息 清除通知 分类"),
  IDLE("闲置应用", "应用整理", "很久没用 不常用 保留 卸载"),
  GRANTS("权限管理", "应用整理", "位置 相机 麦克风 手机 隐私 通讯录 授权"),
  GROWTH("空间变化榜", "应用整理", "占用变化 增长 聊天 视频 微信 qq 整理指南"),
  LARGE_IDLE("闲置大应用", "应用整理 › 空间变化榜", "归档 不常用 卸载"),
  REBOUND("缓存回涨", "应用整理 › 空间变化榜", "缓存恢复 反弹 增长"),
  RANK("通知排行", "应用整理", "通知统计 次数 打扰 消息 频率 今天 昨天 昨日 通知数量"),
  REVIEW("权限复查", "应用整理", "新增授权 隐私 闲置"),
  SETTINGS("设置与隐私", "运行内存", "动画 减弱动态效果 开关 首页建议 自动记录 文件夹授权 清空 清空记录 历史 权限 帮助 版本"),
  BIG_VIDEO("大视频", "存储清理 › 相册整理", "视频 视频大小 影片 大文件 录像 电影"),
  WIDGET("桌面小组件", "运行内存或存储清理", "桌面快捷方式 卡片 小部件 widget"),
  FILE_LOG("文件与相册记录", "存储清理", "文件清理记录 文件记录 相册记录 最近删除 恢复记录 操作历史 存储记录 回收站记录");

  static final String PIN = "home_tool_v1";
  final String title, path, keywords;

  ToolCatalog(String title, String path, String aliases) {
    this.title = title;
    this.path = path;
    keywords = AppSearchQuery.index(title, path, aliases);
  }

  static ToolCatalog named(String name) {
    if (name == null || name.isEmpty()) return null;
    for (ToolCatalog tool : values()) if (tool.name().equals(name)) return tool;
    return null;
  }

  static List<ToolCatalog> results(String text) {
    return results(text, null);
  }

  static List<ToolCatalog> results(String text, ToolCatalog first) {
    AppSearchQuery query = new AppSearchQuery(text);
    List<ToolCatalog> found = new ArrayList<>();
    for (ToolCatalog item : values()) {
      if (!query.matches(item.keywords)) continue;
      if (query.empty() ? item == first : item.title.equals(text.trim())) found.add(0, item);
      else found.add(item);
    }
    return found;
  }
}
