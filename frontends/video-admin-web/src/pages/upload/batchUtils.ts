/** 批量上传纯函数工具 — 独立模块便于单元测试 */

export interface ParsedRow {
  key: number;
  title: string;
  cate: string;
  keyword: string;
  tags: string;
  coverPath: string;
  videoPath: string;
}

/**
 * 解析 CSV 文本（处理双引号包裹的逗号）
 * 每行 6 列：标题,分类,关键词,标签,封面路径,视频路径
 * key 为 CSV 文件中的原始行号（跳过空行但保留行号，方便对照文件定位）
 */
export function parseCSV(text: string): ParsedRow[] {
  return text
    .split('\n')
    .map((line, index) => ({ line: line.trim(), num: index + 1 }))
    .filter((x) => x.line.length > 0)
    .map(({ line, num }) => {
      const parts: string[] = [];
      let current = '';
      let inQuotes = false;
      for (const ch of line) {
        if (ch === '"') {
          inQuotes = !inQuotes;
          continue;
        }
        if (ch === ',' && !inQuotes) {
          parts.push(current.trim());
          current = '';
          continue;
        }
        current += ch;
      }
      parts.push(current.trim());

      return {
        key: num,
        title: parts[0] || '',
        cate: parts[1] || '',
        keyword: parts[2] || '',
        tags: parts[3] || '',
        coverPath: parts[4] || '',
        videoPath: parts[5] || '',
      };
    });
}

/** 取文件扩展名（含点），无扩展名返回空串 */
export function extOf(name: string): string {
  const i = name.lastIndexOf('.');
  return i >= 0 ? name.slice(i) : '';
}

/** 归一化相对路径：反斜杠转正斜杠，去掉 ./ 前缀 */
export function normalizePath(p: string): string {
  return p.replace(/\\/g, '/').replace(/^\.\//, '');
}

/** 判断是否为 HTTP(S) 地址 */
export function isHttpUrl(p: string): boolean {
  return p.startsWith('http://') || p.startsWith('https://');
}

/**
 * 从文件夹文件 Map（key 为 webkitRelativePath 归一化结果）中查找文件
 * 找不到返回 undefined
 *
 * 降级匹配策略（兼容不同浏览器的 webkitRelativePath 差异）：
 * ① 精确匹配        conver/001.jpg == conver/001.jpg
 * ② 去掉首层再匹配  20260813/conver/001.jpg → conver/001.jpg
 *    （macOS Chrome 会把所选文件夹名作为第一层带上）
 */
export function findFile(
  fileMap: Map<string, File>,
  path: string
): File | undefined {
  const target = normalizePath(path);

  // ① 精确匹配
  const exact = fileMap.get(target);
  if (exact) return exact;

  // ② 去掉首层后匹配（唯一才返回，多个同名则视为不匹配，避免静默选错文件）
  let strippedMatch: File | undefined;
  let matchCount = 0;
  for (const [key, file] of fileMap) {
    const slash = key.indexOf('/');
    if (slash > 0 && key.slice(slash + 1) === target) {
      strippedMatch = file;
      matchCount++;
    }
  }
  return matchCount === 1 ? strippedMatch : undefined;
}

/**
 * 从 FileList 构建 webkitRelativePath → File 的 Map
 */
export function buildFileMap(files: FileList): Map<string, File> {
  const map = new Map<string, File>();
  for (const f of Array.from(files)) {
    const rel = (f as File & { webkitRelativePath?: string }).webkitRelativePath;
    if (rel) map.set(normalizePath(rel), f);
  }
  return map;
}
