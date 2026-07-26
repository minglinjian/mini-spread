# 视频批量上传 — 技术设计

## 项目概述

在现有 video-admin-web 和 video-admin-service 中新增批量上传功能。管理员通过上传一个 CSV 文本文件，文件中每行描述一个视频（标题 + 封面本地路径 + 视频本地路径），后端逐行读取本地文件、复制到 uploads/ 目录、写入数据库。已有的单文件上传和微信小程序不受影响。

---

## 一、CSV 文件格式

### 1.1 格式规范

```
标题,封面本地路径,视频本地路径
```

- 编码：UTF-8
- 分隔符：逗号（`,`）
- 标题含逗号时需用双引号包裹：`"标题,含逗号",/path/cover.jpg,/path/video.mp4`
- 每行一条记录，无表头行

### 1.2 示例

```csv
搞笑猫咪合集,/data/imports/cat_cover.jpg,/data/imports/cat_video.mp4
美食教程,/data/imports/food_cover.jpg,/data/imports/food_video.mp4
"旅行,美食季",/data/imports/travel_cover.jpg,/data/imports/travel_video.mp4
```

---

## 二、后端新增（video-admin-service :8082）

### 2.1 新增文件清单

| 文件 | 说明 |
|------|------|
| `dto/BatchUploadResult.java` | 批量上传结果：总数、成功数、失败列表 |

### 2.2 修改文件清单

| 文件 | 改动 |
|------|------|
| `controller/VideoAdminController.java` | 新增 `POST /api/admin/video/batch-upload` |
| `service/VideoAdminService.java` | 新增 `batchUpload` 方法签名 |
| `service/impl/VideoAdminServiceImpl.java` | 实现批量上传逻辑 |

### 2.3 新增接口

#### 批量上传

```
POST /api/admin/video/batch-upload
Content-Type: multipart/form-data

请求:
  file - CSV 文件（text/csv）
```

响应：
```json
{
  "code": 200,
  "data": {
    "total": 10,
    "success": 8,
    "failures": [
      { "line": 3, "title": "xxx", "reason": "封面文件不存在: /path/to/cover.jpg" },
      { "line": 7, "title": "yyy", "reason": "视频文件不存在: /path/to/video.mp4" }
    ]
  }
}
```

### 2.4 处理逻辑

```
POST /api/admin/video/batch-upload
  → 接收 CSV 文件
  → 逐行解析（跳过空行）
    ├─ 校验: 必须有 3 列
    ├─ title 为空 → 记录失败，继续下一条
    ├─ coverPath 指向的文件不存在 → 记录失败，继续下一条
    ├─ videoPath 指向的文件不存在 → 记录失败，继续下一条
    ├─ 文件存在 → 读取 → FileStorageService.save → 写入 t_video (status=1)
    └─ 异常 → 记录失败，继续下一条
  → 返回 BatchUploadResult(total, success, failures)
```

**关键点：**
- 逐行处理，单条失败不影响后续行
- 不新增外部依赖，手动解析 CSV（处理逗号分隔 + 双引号转义）
- 封面/视频文件通过 `Files.readAllBytes` 读取 → 构造 `MockMultipartFile` → 复用 `FileStorageService.saveCover/saveVideo`
- 每条成功记录 insert 后立即写入数据库

### 2.5 DTO 设计

```java
// BatchUploadResult.java
public class BatchUploadResult {
    private int total;       // 总行数
    private int success;     // 成功数
    private List<Failure> failures;

    public static class Failure {
        private int line;       // 行号（从 1 开始）
        private String title;   // 标题（解析失败则为空）
        private String reason;  // 失败原因
    }
}
```

---

## 三、前端新增（video-admin-web）

### 3.1 修改文件清单

| 文件 | 改动 |
|------|------|
| `src/api/video.ts` | 新增 `batchUpload` API 函数 |
| `src/pages/upload/BatchUploadPage.tsx` | **新建**，批量上传页面 |
| `src/App.tsx` | 新增路由 `/videos/upload/batch`，指向 BatchUploadPage |
| `src/components/AppLayout.tsx` | 侧边栏菜单新增"批量上传"入口 |

### 3.2 新增路由

| 路径 | 组件 | 认证 |
|------|------|------|
| `/videos/upload/batch` | BatchUploadPage | 是 |

### 3.3 BatchUploadPage 设计

```
┌─────────────────────────────────────────────────┐
│  批量上传视频                                    │
│                                                 │
│  说明：上传 CSV 文件，每行格式：                  │
│    标题,封面路径,视频路径                        │
│                                                 │
│  [选择 CSV 文件]  example_batch.csv              │
│                                                 │
│  ┌─────────────────────────────────────────────┐ │
│  │ # │ 标题           │ 封面路径    │ 视频路径   │ │
│  ├─────────────────────────────────────────────┤ │
│  │ 1 │ 搞笑猫咪合集   │ /data/...   │ /data/... │ │
│  │ 2 │ 美食教程       │ /data/...   │ /data/... │ │
│  │ 3 │ 旅行,美食季    │ /data/...   │ /data/... │ │
│  └─────────────────────────────────────────────┘ │
│                                                 │
│                              共 3 条   [提交]    │
└─────────────────────────────────────────────────┘
```

**交互逻辑：**
1. 用户选择 CSV 文件
2. 前端 `FileReader` 读取文本 → 逐行解析 → 表格预览（纯前端解析，不调后端）
3. 用户点击"提交" → 将 CSV 文件以 multipart/form-data 上传到后端
4. 后端返回结果 → `Modal` 展示摘要：总数、成功数、失败明细
5. 失败明细使用 Ant Design `Table` 展示行号、标题、原因

### 3.4 CSV 前端解析（预览用）

```ts
// 简易 CSV 解析（处理双引号转义逗号）
function parseCSV(text: string): Array<{ title: string; coverPath: string; videoPath: string }> {
  return text.split('\n')
    .map(line => line.trim())
    .filter(line => line.length > 0)
    .map(line => {
      // 处理引号包裹的字段
      const parts: string[] = [];
      let current = '';
      let inQuotes = false;
      for (const ch of line) {
        if (ch === '"') { inQuotes = !inQuotes; continue; }
        if (ch === ',' && !inQuotes) { parts.push(current.trim()); current = ''; continue; }
        current += ch;
      }
      parts.push(current.trim());
      return { title: parts[0] || '', coverPath: parts[1] || '', videoPath: parts[2] || '' };
    });
}
```

### 3.5 新增 API 函数

```ts
// api/video.ts

export interface BatchUploadResult {
  total: number;
  success: number;
  failures: Array<{ line: number; title: string; reason: string }>;
}

export async function batchUpload(file: File): Promise<BatchUploadResult> {
  const formData = new FormData();
  formData.append('file', file);
  const res = await client.post('/admin/video/batch-upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}
```

---

## 四、数据流

```
用户选择 CSV 文件
  → 前端 FileReader 解析 → 表格预览
  → 用户点击提交
  → POST /api/admin/video/batch-upload (multipart CSV)
  → 后端逐行处理:
    1. 解析标题、封面路径、视频路径
    2. Files.readAllBytes(封面路径) → MockMultipartFile → fileStorageService.saveCover()
    3. Files.readAllBytes(视频路径) → MockMultipartFile → fileStorageService.saveVideo()
    4. videoMapper.insert(Video)
  → 返回 BatchUploadResult
  → 前端 Modal 展示结果摘要
```

---

## 五、边界与约束

| 项 | 说明 |
|------|------|
| CSV 大小 | 无硬性限制（学习项目），建议不超过 100 行 |
| 文件路径 | 服务器本地绝对路径，需保证后端进程有读取权限 |
| 文件格式 | 仅 CSV（逗号分隔，UTF-8），不做 JSON/Excel 支持 |
| 错误处理 | 单条失败不影响后续，全部处理完返回汇总 |
| 认证 | 复用现有 JWT 拦截器，需登录后调用 |
| 已有接口兼容 | 单文件上传 `POST /api/admin/video/upload` 不变 |
