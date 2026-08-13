import { describe, it, expect } from 'vitest';
import {
  parseCSV,
  extOf,
  normalizePath,
  isHttpUrl,
  findFile,
  buildFileMap,
} from './batchUtils';

describe('parseCSV', () => {
  it('解析标准三列 CSV', () => {
    const rows = parseCSV('养生视频,covers/001.jpg,videos/001.mp4');
    expect(rows).toEqual([
      { key: 1, title: '养生视频', coverPath: 'covers/001.jpg', videoPath: 'videos/001.mp4' },
    ]);
  });

  it('处理双引号包裹的逗号', () => {
    const rows = parseCSV('"标题,带逗号",covers/001.jpg,videos/001.mp4');
    expect(rows[0].title).toBe('标题,带逗号');
  });

  it('跳过空行但保留原始行号', () => {
    const rows = parseCSV('a,b,c\n\n  \nd,e,f');
    expect(rows).toHaveLength(2);
    expect(rows[1].key).toBe(4); // 'd,e,f' 是文件第 4 行
  });

  it('缺列时补空串', () => {
    const rows = parseCSV('只有标题');
    expect(rows[0]).toEqual({ key: 1, title: '只有标题', coverPath: '', videoPath: '' });
  });

  it('空文本返回空数组', () => {
    expect(parseCSV('')).toEqual([]);
  });
});

describe('extOf', () => {
  it('取扩展名', () => {
    expect(extOf('cover.jpg')).toBe('.jpg');
    expect(extOf('video.MP4')).toBe('.MP4');
    expect(extOf('a.b.c.mp4')).toBe('.mp4');
  });

  it('无扩展名返回空串', () => {
    expect(extOf('noext')).toBe('');
  });
});

describe('normalizePath', () => {
  it('反斜杠转正斜杠', () => {
    expect(normalizePath('covers\\001.jpg')).toBe('covers/001.jpg');
  });

  it('去掉 ./ 前缀', () => {
    expect(normalizePath('./covers/001.jpg')).toBe('covers/001.jpg');
  });

  it('空路径不变', () => {
    expect(normalizePath('')).toBe('');
  });
});

describe('isHttpUrl', () => {
  it('识别 http/https', () => {
    expect(isHttpUrl('http://a.com/x.jpg')).toBe(true);
    expect(isHttpUrl('https://a.com/x.jpg')).toBe(true);
    expect(isHttpUrl('covers/001.jpg')).toBe(false);
    expect(isHttpUrl('')).toBe(false);
  });
});

describe('buildFileMap + findFile', () => {
  it('构建 Map 并按相对路径查找', () => {
    const list = [
      { webkitRelativePath: 'covers/001.jpg', name: '001.jpg', size: 1 },
      { webkitRelativePath: 'videos/001.mp4', name: '001.mp4', size: 2 },
    ] as unknown as FileList;
    const map = buildFileMap(list);

    expect(map.size).toBe(2);
    const f = findFile(map, 'covers/001.jpg');
    expect(f?.name).toBe('001.jpg');

    const f2 = findFile(map, './covers/001.jpg');
    expect(f2?.name).toBe('001.jpg');

    expect(findFile(map, 'covers/不存在.jpg')).toBeUndefined();
  });

  it('macOS Chrome 路径带所选文件夹名首层，降级匹配成功', () => {
    const list = [
      { webkitRelativePath: '20260813/covers/001.jpg', name: '001.jpg', size: 1 },
      { webkitRelativePath: '20260813/videos/001.mp4', name: '001.mp4', size: 2 },
    ] as unknown as FileList;
    const map = buildFileMap(list);

    // CSV 路径无首层，去掉 macOS 多出的首层后匹配
    const f = findFile(map, 'covers/001.jpg');
    expect(f?.name).toBe('001.jpg');

    // 精确匹配优先级更高
    const f2 = findFile(map, '20260813/covers/001.jpg');
    expect(f2?.name).toBe('001.jpg');
  });

  it('去掉首层后匹配到多个同名文件时返回 undefined（防选错）', () => {
    const list = [
      { webkitRelativePath: '20260813/covers/001.jpg', name: '001.jpg', size: 1 },
      { webkitRelativePath: '20260809/covers/001.jpg', name: '001.jpg', size: 3 },
    ] as unknown as FileList;
    const map = buildFileMap(list);

    // 两个文件去掉首层后都是 covers/001.jpg，歧义 → 不匹配
    expect(findFile(map, 'covers/001.jpg')).toBeUndefined();
  });
});
