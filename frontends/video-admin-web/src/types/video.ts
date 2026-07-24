export interface Video {
  id: number;
  title: string;
  coverPath: string;
  coverUrl: string;
  filePath: string;
  videoUrl: string;
  duration: number;
  likeCount: number;
  shareCount: number;
  favCount: number;
  playCount: number;
  status: number; // 1-正常 0-下架
  createdAt: string;
  updatedAt: string;
}

export interface VideoPageResponse {
  records: Video[];
  total: number;
  page: number;
  size: number;
}
