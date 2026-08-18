# 小程序分享 share_id 生成与解析方案

- 日期：2026-08-18
- 状态：已实现（2026-08-18 归档标注）
- 范围：`frontends/wechat-app`（utils/shareId.js 新增 + config.js）+ `docs/design.md`；后端零改动

## 1. 背景与目标

为后续分享链路（分享时生成、点击卡片进入时解析归因）提供 share_id 的编解码能力。本方案只设计 share_id 本身的生成与解析，分享入口（onShareAppMessage）、卡片进入解析接入、归因上报等业务逻辑后续添加。

用户需求原文：

1. version（share_id 版本号，可配置），取值 0-f，一位，超过报错
2. user_flag，取值 0-f，一位（0: 使用 user_id，1: 使用 visitor_id）
3. user_hex（user_id 可用时为 user_id 的 16 进制，否则为 visitor_id；两者皆无会被登录状态机拦截，到不了这步）
4. user_hex_len_hex（user_hex 长度的 16 进制），转换出来只有一位，超过报错
5. video_id_hex（video_id 的 16 进制）
6. video_id_hex_len_hex（长度的 16 进制），只有一位，超过报错
7. ts_hex（10 位时间戳的 16 进制）
8. ts_hex_len_hex（长度的 16 进制），只有一位，超过报错

`share_id = version + user_flag + user_hex_len_hex + user_hex + video_id_hex_len_hex + video_id_hex + ts_hex_len_hex + ts_hex`

按位生成和解析，有任何不符合要求的都报错、返回空。

已与用户确认的决策：

| 问题 | 决策 |
|---|---|
| 代码位置 | **纯小程序端** `utils/shareId.js` 纯函数工具（生成/解析均在小程序内发生；格式是确定性协议，后端将来做归因可用同一算法重实现） |
| 防伪 | **只做格式校验**（防坏数据、不防伪造；伪造 share_id 只会产生脏归因数据，无安全风险） |
| 版本迭代 | 解析失败即报错；**`config.shareIdVersion` 仅生成时使用**；解析按 version 字段本身分发解析逻辑（当前仅实现 0），未知版本 → 报错，已实现的历史版本持续支持（向后兼容，不丢数据） |

## 2. 现状

- 小程序无任何分享逻辑（无 onShareAppMessage、无 share 相关代码），本方案为从无到有新增工具模块。
- `userId`：user-service 落库 `t_user.id`（BIGINT 自增），经 JSON 传输到小程序为 JS Number。
- `visitorId`：`utils/visitor.js` 生成，**BASE62 字符集（0-9A-Za-z）、12 位**（config.visitorIdLength），存本地 Storage；**含 g-z 字符，不能通过 hex 校验**。
- `videoId`：`t_video_info.id`（BIGINT 自增），JSON 传输为 JS Number。
- 身份可用性由 app.js 登录状态机保证：userId 与 visitorId 至少有一个（皆无时进入拦截态，分享无法发生）。

## 3. 总体方案

### 3.1 格式布局（8 段）

```
share_id = version(1) + user_flag(1) + user_len(1) + user(变长) + video_len(1) + video(变长) + ts_len(1) + ts(变长)
```

| 段 | 位数 | 规则 |
|---|---|---|
| version | 1 | hex 0-f；生成值来自 `config.shareIdVersion`；解析按该字段分发解析逻辑：已实现的格式版本正常解析（当前仅 0），未实现版本 → 报错 |
| user_flag | 1 | 0 = user_id，1 = visitor_id；解析时 2-f → 报错（未定义） |
| user_len | 1 | user 段长度（hex）；0 → 报错（段不能为空）；长度 > 15 无法用 1 位表示 → 报错 |
| user | 变长 | flag=0：user_id 的 hex（字符集 `[0-9a-fA-F]`）；flag=1：visitor_id 原样（字符集 `[0-9A-Za-z]`，BASE62） |
| video_len | 1 | 规则同 user_len |
| video | 变长 | video_id 的 hex（字符集 `[0-9a-fA-F]`） |
| ts_len | 1 | 规则同 user_len |
| ts | 变长 | 10 位十进制秒级时间戳的 hex（实际 8-9 位） |

典型长度：登录用户分享约 16 字符；访客分享约 26 字符（visitor_id 12 位）。

**命名修正**：需求中 user 段名为 user_hex，但 flag=1 时内容为 BASE62 而非 hex（visitor_id 含 g-z）。字段名沿用 user 段，解析时按 flag 区分字符集校验。

**visitor_id 长度**：flag=1 段只校验 BASE62 字符集与长度 ≤ 15，**不强制等于 config.visitorIdLength**（将来调整 visitorIdLength 时，旧 share_id 仍可解析）。

### 3.2 utils/shareId.js API

```js
const config = require('../config')

/**
 * 生成 share_id
 * @param {object} params  { userId, visitorId, videoId, ts? }
 * @returns {string} 成功返回 share_id；失败返回 '' 并 console.error（不抛异常）
 */
function generateShareId({ userId, visitorId, videoId, ts }) { ... }

/**
 * 解析 share_id（严格模式，有任何不符合要求即失败）
 * @param {string} shareId
 * @returns {object|null} 成功返回 { version, userFlag, userId, visitorId, videoId, ts }；
 *   失败返回 null 并 console.error（不抛异常）
 */
function parseShareId(shareId) { ... }

module.exports = { generateShareId, parseShareId }
```

- 生成身份选择：userId 非空 → flag=0 用 userId；否则 visitorId 非空 → flag=1 用 visitorId；**两者皆空 → 报错返回 ''**（防御性，正常流程登录状态机保证至少有一个）。
- ts 可选，默认 `Math.floor(Date.now() / 1000)`。
- parse 返回对象：flag=0 时 userId 有值、visitorId 为 null；flag=1 时反之。videoId / ts 均为 Number；version 为本次解析实际采用的格式版本（调用方据此感知新旧格式）。
- 失败约定与 utils/visitor.js 风格一致：不抛异常、console.error 留痕、返回空值。

### 3.3 边界规则（生成侧与解析侧对称校验）

| 规则 | 生成侧 | 解析侧 |
|---|---|---|
| 段长上限 | hex 长度 > 15 → 报错（1 位长度无法表示） | len 位读出为 0 → 报错；剩余字符串长度 < len → 报错（截断） |
| 数值安全 | id（指 userId（flag=0 时）与 videoId）必须为正整数且 ≤ Number.MAX_SAFE_INTEGER（2^53-1，hex ≤ 14 位），超出 → 报错（防精度丢失；MySQL BIGINT 理论最大 hex 16 位，超过 1 位长度上限） | hex 段无前导 0、数值 > 0，否则 → 报错；15 位 hex 属格式合法（parseInt 超 2^53 精度不保证，真实 id 远小于 2^53，实际不会出现，不额外拦截） |
| ts | 必须为 10 位十进制整数（1e9 ≤ ts < 1e10，2001-09 ~ 2286-11），否则 → 报错 | 还原后同样校验为 10 位十进制整数（防伪造短段） |
| 大小写 | 生成全小写 | hex 段大小写不敏感（`[0-9a-fA-F]`）；BASE62 段大小写敏感（`[0-9A-Za-z]`） |
| version | 从 `config.shareIdVersion` 读出（须为 0-15 整数，否则 → 报错） | 字符为 hex 且属于已实现的格式版本（当前仅 0），否则 → 报错；**不比较 config**（历史版本向后兼容） |
| 段内容 | user 段校验：flag=0 由 id.toString(16) 产生（天然无前导 0）；flag=1 校验 BASE62 字符集与长度 ≤ 15，否则 → 报错 | 按 flag 校验对应字符集，非法 → 报错 |
| 整体结构 | — | 按位读 version → flag → len → slice → len → slice → len → slice，任何一步失败 → 报错；解析完成后必须恰好消费完整串（尾部多字符 → 报错）；总长不足 8 → 报错 |

### 3.4 config.js

```js
// share_id 版本号（0-f 单字符 hex；仅生成时使用，格式演进时递增；
// 解析按 share_id 内 version 字段分发，旧版本持续支持，未知版本报错）
shareIdVersion: 0,
```

### 3.5 docs/design.md 同步

- 「微信小程序前端设计」章节新增小节 `utils/shareId.js（分享ID）`：格式布局（8 段）、严格校验规则、版本机制（`config.shareIdVersion` 仅生成使用；解析按 version 字段分发，历史版本向后兼容，未知版本报错）
- `config.js` 小节补充 `shareIdVersion: 0` 说明（仅生成使用）

### 3.6 备选方案（已否决）

| 方案 | 说明 | 结论 |
|---|---|---|
| 定长字段（version+flag+user 定宽+video 定宽+ts 定宽，无长度位） | 总长更长（约 36 字符），定宽锁死 id 上限，版本演进不灵活 | 否决 |
| 后端不透明 token + 映射表 | 需加表加接口，且防伪仍不成立；与「只设计生成解析」冲突 | 否决 |

## 4. 不做的事（明确排除）

- 分享入口（onShareAppMessage、path 拼接 share_id）
- 卡片进入时的解析接入（onLoad options 读取 share_id）与归因上报
- ts 时效性校验（过期判断）、防伪签名/校验位
- 后端零改动
- 不新增自动化测试（仓库无测试惯例；验证用临时 node 脚本，不提交）

## 5. 验证方式

shareId.js 不依赖 wx API（仅 require config.js，纯函数），可直接用 node 跑临时脚本验证（脚本不提交）：

1. roundtrip：生成 → 解析，userId 模式与 visitorId 模式均完整还原（version / userFlag / userId / visitorId / videoId / ts）
2. 非法输入解析（均返回 null）：空串、总长 < 8、version 为未实现版本（1-f 及非 hex 字符）、flag=2-f、len 位为 0、段字符集非法（flag=0 段含 g-z、flag=1 段含非 BASE62 字符）、ts 还原后非 10 位十进制、前导 0、数值 0、尾部多字符、段截断
3. 非法入参生成（均返回 ''）：userId 与 visitorId 皆空、videoId 缺失 / 非正整数 / > 2^53-1、ts 非 10 位十进制、flag=1 时 visitorId 含非法字符或超长
4. ts 默认值：不传 ts 时生成可解析且 ts 接近当前时间
5. 微信开发者工具：模块加载无语法错误（小程序环境 require 正常）
