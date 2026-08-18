# 视频管理后台 — 技术设计

- 状态：已实现（2026-08-18 归档标注）

## 项目概述

在现有 mini-spread 项目中新增一个 PC Web 视频管理后台（video-admin-web），与已有的视频管理服务（video-admin-service :8082）交互。同时在管理服务中新增 JWT 认证、分页列表搜索、发布上架等接口。已有的微信小程序（wechat-app）不受影响。

---

## 目录调整

现有 `frontend/` 重命名为 `wechat-app/`，新增 `video-admin-web/`：

```
mini-spread/
├── backend/
│   ├── video-admin-service/      # ← 新增 JWT 认证 + 列表/搜索/发布接口
│   ├── user-service/
│   ├── video-recommend-service/
│   └── log-service/
├── wechat-app/                   # ← 原 frontend/ 改名，内容不变
├── video-admin-web/              # ← 新建 React 管理后台
├── docs/
└── docker-compose.yml
```

---

## 一、后端新增（video-admin-service :8082）

### 1.1 新增依赖

在 `pom.xml` 中增加：

```xml
<!-- JWT -->
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-api</artifactId>
    <version>0.12.5</version>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-impl</artifactId>
    <version>0.12.5</version>
    <scope>runtime</scope>
</dependency>
<dependency>
    <groupId>io.jsonwebtoken</groupId>
    <artifactId>jjwt-jackson</artifactId>
    <version>0.12.5</version>
    <scope>runtime</scope>
</dependency>
```

### 1.2 新增配置 `application.yml`

```yaml
# 管理员认证配置
admin:
  username: admin
  password: admin123
  jwt:
    secret: mini-spread-admin-secret-key-2026
    expiration: 86400000  # 24小时
```

### 1.3 新增文件清单

| 文件 | 说明 |
|------|------|
| `config/JwtUtil.java` | JWT 生成、校验、解析工具类 |
| `config/JwtAuthInterceptor.java` | 拦截器：校验 `Authorization: Bearer <token>` |
| `config/WebMvcConfig.java` | 修改：注册拦截器，放行 `/api/admin/login` |
| `controller/AuthController.java` | `POST /api/admin/login` |
| `dto/AdminLoginRequest.java` | 登录请求体 |
| `dto/AdminLoginResponse.java` | 登录响应体 |
| `dto/VideoPageRequest.java` | 分页查询参数 |

### 1.4 修改文件清单

| 文件 | 改动 |
|------|------|
| `controller/VideoAdminController.java` | 增加 `GET /list`、`POST /{id}/publish`；合并 update 接口 |
| `service/VideoAdminService.java` | 增加 `listVideos`、`publish`、`update` 方法签名 |
| `service/impl/VideoAdminServiceImpl.java` | 实现新方法 |
| `mapper/VideoMapper.java` | 增加分页搜索查询 `selectPageWithSearch` |
| `entity/Video.java` | `updatedAt` 字段需要手动设置（目前无 `@TableField` 自动填充）；所有 update 操作需 `video.setUpdatedAt(LocalDateTime.now())` |

### 1.5 API 接口详细设计

#### 管理员登录

```
POST /api/admin/login
Content-Type: application/json

请求: { "username": "admin", "password": "admin123" }

成功响应:
{
  "code": 200,
  "data": {
    "token": "eyJhbGciOiJIUzI1NiJ9..."
  }
}

失败响应:
{ "code": 401, "message": "用户名或密码错误" }
```

- 用户名/密码从 `application.yml` 读取
- 登录成功生成 JWT token，有效期 24h
- 后续所有 `/api/admin/**` 请求（除 `/api/admin/login`）需携带 `Authorization: Bearer <token>`

#### 视频分页列表 + 搜索

```
GET /api/admin/video/list?page=1&size=10&keyword=

参数:
  page     - 页码，从 1 开始（必填，默认 1）
  size     - 每页条数（必填，默认 10）
  keyword  - 搜索关键词（可选）

搜索逻辑:
  - keyword 为空: 无条件分页查询，按 created_at DESC 排序
  - keyword 为纯数字: WHERE id = #{keyword} OR title LIKE '%keyword%'
  - keyword 非纯数字: WHERE title LIKE '%keyword%'

响应:
{
  "code": 200,
  "data": {
    "records": [
      {
        "id": 1,
        "title": "视频标题",
        "coverPath": "covers/uuid.jpg",
        "coverUrl": "http://localhost:8082/uploads/covers/uuid.jpg",
        "filePath": "videos/uuid.mp4",
        "videoUrl": "http://localhost:8082/uploads/videos/uuid.mp4",
        "duration": 30,
        "likeCount": 100,
        "shareCount": 50,
        "favCount": 30,
        "playCount": 1000,
        "status": 1,
        "createdAt": "2026-07-24T14:30:05",
        "updatedAt": "2026-07-24T15:10:22"
      }
    ],
    "total": 100,
    "page": 1,
    "size": 10
  }
}
```

- `coverUrl` 和 `videoUrl` 由服务端拼接完整 URL（`http://{host}:8082/uploads/{path}`），前端直接使用
- 返回的 `records` 包含 Video 全部字段

#### 修改视频信息（增强，合并标题和封面修改）

```
PUT /api/admin/video/{id}
Content-Type: multipart/form-data

请求:
  title     - 新标题（可选，不传则不修改）
  coverFile - 新封面文件（可选，不传则不修改）

要求: title 和 coverFile 至少传一个

响应:
{ "code": 200, "data": { "id": 1, "title": "新标题" } }
```

- 废弃原有单独的 `PUT /{id}`（仅改标题）和 `PUT /{id}/cover`（仅改封面）
- 统一为一个接口，title 和 coverFile 均为可选

#### 发布视频

```
POST /api/admin/video/{id}/publish

响应: { "code": 200 }
```

- `UPDATE t_video SET status = 1 WHERE id = ?`
- 与现有 `POST /{id}/offline`（status = 0）对称

#### 现有接口保留不变

| 接口 | 说明 |
|------|------|
| `POST /api/admin/video/upload` | 上传视频（不变） |
| `POST /api/admin/video/{id}/offline` | 下架视频（不变，加 JWT 保护） |
| `GET /uploads/**` | 静态文件服务（不变，无需认证） |

### 1.6 JWT 认证流程

```
请求 → JwtAuthInterceptor.preHandle()
  ├─ 路径匹配 /api/admin/login → 放行
  ├─ 路径匹配 /uploads/**      → 放行（静态资源，不走拦截器）
  ├─ Header 无 Authorization   → 401
  ├─ Token 过期或无效           → 401
  └─ Token 有效                → 放行
```

### 1.7 VideoMapper 新增查询

```java
// Mapper 接口新增方法
// 搜索逻辑：CAST(id AS CHAR) 实现 ID 精确匹配，title LIKE 实现标题模糊搜索
@Select("<script>" +
    "SELECT * FROM t_video " +
    "<where>" +
    "  <if test='keyword != null and keyword != \"\"'>" +
    "    AND (CAST(id AS CHAR) = #{keyword} OR title LIKE CONCAT('%', #{keyword}, '%'))" +
    "  </if>" +
    "</where>" +
    "ORDER BY created_at DESC " +
    "LIMIT #{offset}, #{size}" +
    "</script>")
List<Video> selectPageWithSearch(
    @Param("keyword") String keyword,
    @Param("offset") long offset,
    @Param("size") long size
);

@Select("<script>" +
    "SELECT COUNT(*) FROM t_video " +
    "<where>" +
    "  <if test='keyword != null and keyword != \"\"'>" +
    "    AND (CAST(id AS CHAR) = #{keyword} OR title LIKE CONCAT('%', #{keyword}, '%'))" +
    "  </if>" +
    "</where>" +
    "</script>")
long countWithSearch(@Param("keyword") String keyword);
```

---

## 二、前端项目 video-admin-web

### 2.1 技术选型

| 项 | 选择 | 说明 |
|------|------|------|
| 框架 | React 18 + TypeScript | 已确定 |
| 构建工具 | Vite 5 | 快速开发构建 |
| UI 组件库 | Ant Design 5 | 表格、表单、分页、上传、消息提示 |
| 路由 | React Router 6 | `createBrowserRouter` |
| HTTP 客户端 | Axios | 拦截器统一注入 JWT |
| 状态管理 | React Context + useReducer | 管理登录态 |
| 时间格式化 | dayjs | 配合 Ant Design 日期组件 |

### 2.2 项目结构

```
video-admin-web/
├── index.html
├── package.json
├── vite.config.ts
├── tsconfig.json
├── tsconfig.node.json
├── src/
│   ├── main.tsx                       # ReactDOM.createRoot 入口
│   ├── App.tsx                        # RouterProvider
│   ├── vite-env.d.ts
│   ├── api/
│   │   ├── client.ts                  # Axios 实例 + 请求/响应拦截器
│   │   └── video.ts                   # 视频管理 API 函数
│   ├── context/
│   │   └── AuthContext.tsx            # 登录态 Context + Provider + useAuth hook
│   ├── components/
│   │   ├── AuthGuard.tsx              # 路由守卫组件
│   │   └── AppLayout.tsx             # 侧边栏 + 顶栏 + <Outlet/>
│   ├── pages/
│   │   ├── login/
│   │   │   └── LoginPage.tsx          # 登录表单
│   │   ├── videos/
│   │   │   ├── VideoListPage.tsx      # 视频列表 + 搜索 + 操作
│   │   │   └── EditVideoModal.tsx     # 编辑弹窗（修改标题/封面）
│   │   └── upload/
│   │       └── UploadPage.tsx         # 上传视频页
│   └── types/
│       └── video.ts                   # Video 接口类型定义
```

### 2.3 路由设计

| 路径 | 组件 | 认证 | 说明 |
|------|------|------|------|
| `/login` | LoginPage | 否 | 登录页，已登录则重定向到 `/videos` |
| `/` | — | 是 | 重定向到 `/videos` |
| `/videos` | VideoListPage | 是 | 默认首页，视频列表 |
| `/videos/upload` | UploadPage | 是 | 上传视频 |

路由结构：

```tsx
<AuthProvider>
  <BrowserRouter>
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<AuthGuard />}>
        <Route element={<AppLayout />}>
          <Route path="/" element={<Navigate to="/videos" />} />
          <Route path="/videos" element={<VideoListPage />} />
          <Route path="/videos/upload" element={<UploadPage />} />
        </Route>
      </Route>
    </Routes>
  </BrowserRouter>
</AuthProvider>
```

### 2.4 组件设计

#### AuthContext.tsx

```ts
// 状态
interface AuthState {
  token: string | null;
  isAuthenticated: boolean;
}

// 提供: { token, isAuthenticated, login(username, password), logout() }
// token 持久化到 localStorage，刷新页面不丢失
// login() 调用 POST /api/admin/login，存储 token
// logout() 清除 token，跳转 /login
```

#### client.ts (Axios)

```ts
// baseURL: http://localhost:8082
// 请求拦截器: 从 localStorage 读取 token → 设置 Authorization header
// 响应拦截器: 401 → 清除 token → 跳转 /login；其他错误 → message.error
```

#### AppLayout.tsx

```
┌──────────────────────────────────────────────┐
│  Logo 视频管理系统              [退出登录]    │
├─────────────┬────────────────────────────────┤
│ 导航菜单     │                               │
│  ·全部视频   │        <Outlet />              │
│  ·上传视频   │                               │
│             │                               │
└─────────────┴────────────────────────────────┘
```

- 使用 Ant Design `Layout` + `Menu`
- 当前路径高亮对应菜单项
- 右上角"退出登录"按钮

#### AuthGuard.tsx

```tsx
// 读 AuthContext
// isAuthenticated → <Outlet />
// !isAuthenticated → <Navigate to="/login" />
```

#### LoginPage.tsx

```
┌──────────────────────────────────┐
│                                  │
│         视频管理系统              │
│                                  │
│   ┌──────────────────────┐       │
│   │  用户名              │       │
│   │  [______________]    │       │
│   │                      │       │
│   │  密码                │       │
│   │  [______________]    │       │
│   │                      │       │
│   │  [      登 录     ]  │       │
│   └──────────────────────┘       │
│                                  │
└──────────────────────────────────┘
```

- Ant Design `Form` + `Input` + `Button`
- 调用 `authContext.login(username, password)`
- 成功自动跳转 `/videos`
- 失败显示错误提示

#### VideoListPage.tsx

```
┌───────────────────────────────────────────────────────────────────┐
│ 视频管理                                                          │
│                                                                   │
│ [搜索框: 视频ID/标题...] [搜索] [重置]          [+ 上传视频]      │
│                                                                   │
│ ┌───────────────────────────────────────────────────────────────┐ │
│ │ ID │ 封面 │ 标题 │ 状态 │ 上传时间           │ 最后编辑时间     │ 操作 │
│ ├───────────────────────────────────────────────────────────────┤ │
│ │ 1  │ [图] │ xxx  │ 已发布│ 2026-07-24 14:30:05 │ 2026-07-24 15:10:22 │ [编辑][下架] │
│ │ 2  │ [图] │ yyy  │ 已下架│ 2026-07-23 09:12:33 │ 2026-07-23 09:12:33 │ [编辑][发布] │
│ └───────────────────────────────────────────────────────────────┘ │
│                                                                   │
│                      < 1  2  3  ...  10 >                        │
└───────────────────────────────────────────────────────────────────┘
```

**表格列定义：**

| 列名 | 字段 | 宽度 | 说明 |
|------|------|------|------|
| ID | `id` | 80px | 纯数字 |
| 封面 | `coverUrl` | 100px | `<Image>` 缩略图 80x60 |
| 标题 | `title` | auto | 文本省略 |
| 状态 | `status` | 80px | `<Tag color={status===1?'green':'red'}>` 已发布/已下架 |
| 上传时间 | `createdAt` | 180px | `YYYY-MM-DD HH:mm:ss` |
| 最后编辑时间 | `updatedAt` | 180px | `YYYY-MM-DD HH:mm:ss` |
| 操作 | — | 180px | 编辑按钮 + 发布/下架按钮 |

**功能逻辑：**

- 初始加载：`GET /api/admin/video/list?page=1&size=10`，按 `createdAt` 倒排
- 搜索：输入关键词 → 点搜索 → 带 `keyword` 参数重新请求，页码重置为 1
- 重置：清空搜索框，重新加载第一页
- 分页：Ant Design `Pagination`，每页 10 条，最多展示 10 个页码按钮
- 点击 `[编辑]` → 打开 EditVideoModal
- 点击 `[下架]` → `Modal.confirm` 确认 → 调用 `POST /{id}/offline` → 刷新列表
- 点击 `[发布]` → `Modal.confirm` 确认 → 调用 `POST /{id}/publish` → 刷新列表
- 点击 `[+ 上传视频]` → `navigate('/videos/upload')`
- 状态筛选：可通过 Ant Design `Table` 的 `columns` filter 按状态筛选（前端筛选即可，列表已包含全部数据）

#### EditVideoModal.tsx

```
┌─────────────────────────────┐
│  编辑视频 #1                │
│                             │
│  标题: [_______________]    │
│                             │
│  封面: [当前封面预览图]      │
│        [选择文件]           │
│                             │
│           [取消]  [保存]    │
└─────────────────────────────┘
```

- Ant Design `Modal` + `Form`
- 标题默认显示当前值
- 封面预览图显示当前封面
- 选择新封面文件后会预览
- 保存：`PUT /api/admin/video/{id}`，FormData 提交（仅包含有变化的字段）
- 成功：关闭弹窗 → `message.success` → 刷新父列表

#### UploadPage.tsx

```
┌───────────────────────────────────┐
│  上传视频                         │
│                                   │
│  标题 *  [____________________]   │
│                                   │
│  视频文件 *  [选择文件] xxx.mp4   │
│  封面文件 *  [选择文件] xxx.jpg   │
│                                   │
│              [ 上 传 ]            │
└───────────────────────────────────┘
```

- Ant Design `Form` + `Input` + `Upload`
- 三个字段均为必填
- 视频文件限制：MP4 格式，最大 100MB
- 封面文件限制：JPG/PNG 格式，最大 5MB
- 提交：`POST /api/admin/video/upload`，multipart/form-data
- 上传中按钮禁用并显示 loading
- 成功：`message.success` + 跳转到 `/videos`
- 失败：`message.error` 显示错误信息

### 2.5 API 封装 `api/video.ts`

```ts
import client from './client'

export interface Video {
  id: number
  title: string
  coverPath: string
  coverUrl: string
  filePath: string
  videoUrl: string
  duration: number
  likeCount: number
  shareCount: number
  favCount: number
  playCount: number
  status: number          // 1-正常 0-下架
  createdAt: string
  updatedAt: string
}

export interface VideoPageResponse {
  records: Video[]
  total: number
  page: number
  size: number
}

// 分页列表+搜索
export async function listVideos(page: number, size: number, keyword?: string):
  Promise<VideoPageResponse>

// 上传视频
export async function uploadVideo(title: string, videoFile: File, coverFile: File):
  Promise<{ id: number }>

// 修改视频
export async function updateVideo(id: number, title?: string, coverFile?: File):
  Promise<Video>

// 下架视频
export async function offlineVideo(id: number): Promise<void>

// 发布视频
export async function publishVideo(id: number): Promise<void>

// 登录
export async function login(username: string, password: string):
  Promise<{ token: string }>
```

### 2.6 关键交互逻辑

```
用户访问 /videos
  → AuthGuard 检查 isAuthenticated
  → 未登录 → 重定向 /login
  → 已登录 → AppLayout 渲染 → VideoListPage 挂载 → 请求列表 API

编辑视频
  → 点击 [编辑] → 打开 Modal → 修改标题/封面 → 保存
  → PUT /api/admin/video/{id} → 关闭 Modal → 列表刷新

发布/下架
  → 点击按钮 → Modal.confirm → API 调用 → 列表刷新

上传视频
  → 填写表单 → 选择文件 → 提交 → API 调用 → 跳转列表

Token 过期
  → Axios 响应拦截器 401 → 清除 token → 跳转 /login
```

### 2.7 Vite 配置要点

```ts
// vite.config.ts
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8082',   // 代理到管理服务
        changeOrigin: true,
      },
      '/uploads': {
        target: 'http://localhost:8082',   // 代理静态资源
        changeOrigin: true,
      },
    },
  },
})
```

- 开发环境通过 Vite proxy 解决跨域，无需后端配置 CORS
- 生产环境可将前端构建产物放到 Nginx，反向代理到后端

---

## 三、数据流汇总

```
登录流:
  LoginPage → POST /api/admin/login → 返回 token
           → AuthContext 存储 token + localStorage
           → 跳转 /videos

列表加载流:
  VideoListPage → GET /api/admin/video/list?page=&size=&keyword=
                → 渲染表格 + 分页

编辑流:
  EditVideoModal → PUT /api/admin/video/{id} (multipart)
                 → 刷新 VideoListPage

上传流:
  UploadPage → POST /api/admin/video/upload (multipart)
             → 跳转 /videos

发布/下架流:
  VideoListPage → POST /api/admin/video/{id}/publish | offline
                → 刷新列表

Token 失效流:
  任何 API → 401 → Axios 拦截器 → clearToken → 跳转 /login
```

---

## 四、实现顺序

| 步骤 | 范围 | 内容 |
|------|------|------|
| 1 | 目录 | 将 `frontend/` 重命名为 `wechat-app/` |
| 2 | 后端 | 添加 JWT 依赖到 pom.xml |
| 3 | 后端 | application.yml 增加 admin 配置 |
| 4 | 后端 | 创建 JwtUtil、JwtAuthInterceptor |
| 5 | 后端 | 修改 WebMvcConfig 注册拦截器 |
| 6 | 后端 | 创建 AuthController、DTO |
| 7 | 后端 | 修改 VideoMapper 增加分页搜索方法 |
| 8 | 后端 | 修改 VideoAdminService/Impl 增加 list、publish、合并 update |
| 9 | 后端 | 修改 VideoAdminController 增加 list、publish、合并 update |
| 10 | 前端 | `npm create vite@latest video-admin-web -- -template react-ts` |
| 11 | 前端 | 安装依赖：antd、axios、react-router-dom、dayjs |
| 12 | 前端 | 创建项目骨架：types、api/client、AuthContext、AppLayout、AuthGuard |
| 13 | 前端 | 实现 LoginPage |
| 14 | 前端 | 实现 VideoListPage + EditVideoModal |
| 15 | 前端 | 实现 UploadPage |
| 16 | 前端 | 配置 Vite proxy |
| 17 | 联调 | 启动管理服务 + 前端，完整流程测试 |

---

## 五、边界与约束

| 项 | 说明 |
|------|------|
| 认证范围 | 仅 `/api/admin/**` 接口需要 JWT；`/uploads/**` 静态文件和 `/api/user/**` 等不受影响 |
| 管理员账号 | 单账号，配置在 yml 中，不做多用户和角色管理 |
| Token 存储 | 前端 localStorage，不设 HttpOnly Cookie（学习项目简化处理） |
| 文件大小 | 视频 ≤ 100MB，封面 ≤ 5MB，后端 Spring Multipart 配置一致 |
| 分页限制 | 默认每页 10 条，前端分页组件展示最多 10 个页码 |
| 不修改 filePath | 本期不支持修改视频存储地址 |
| 已有接口兼容 | 微信小程序调用的接口不变，仅新增/增强管理端接口 |
