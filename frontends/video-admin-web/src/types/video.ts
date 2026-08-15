export interface Video {
  id: number;
  title: string;
  coverPath: string;
  coverUrl: string;
  videoPath: string;
  videoUrl: string;
  cate: string; // 分类ID（离线映射）
  keyword: string; // 关键词，逗号分隔
  tags: string; // 标签，逗号分隔
  duration: number;
  status: number; // 1-已发布 0-未上架
  createdAt: string;
  updatedAt: string;
}

export interface VideoPageResponse {
  records: Video[];
  total: number;
  page: number;
  size: number;
}
