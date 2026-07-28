import client from './client';
import type { Video, VideoPageResponse } from '../types/video';

// 登录
export async function login(
  username: string,
  password: string
): Promise<{ token: string }> {
  const res = await client.post('/admin/login', { username, password });
  return res.data.data;
}

// 分页列表 + ID精确匹配 + 标题模糊搜索 + 状态过滤
export async function listVideos(
  page: number,
  size: number,
  id?: number,
  title?: string,
  status?: number
): Promise<VideoPageResponse> {
  const res = await client.get('/admin/video/list', {
    params: {
      page,
      size,
      id: id || undefined,
      title: title || undefined,
      status: status !== undefined ? status : undefined,
    },
  });
  return res.data.data;
}

// 上传视频（服务端中转，已废弃）
export async function uploadVideo(
  title: string,
  videoFile: File,
  coverFile: File
): Promise<{ id: number }> {
  const formData = new FormData();
  formData.append('title', title);
  formData.append('videoFile', videoFile);
  formData.append('coverFile', coverFile);

  const res = await client.post('/admin/video/upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}

// 预签名上传响应
export interface PrepareUploadData {
  videoKey: string;
  coverKey: string;
  videoUploadUrl: string;
  coverUploadUrl: string;
}

// 准备上传 — 获取预签名 URL
export async function prepareUpload(
  title: string,
  videoExt: string,
  coverExt: string
): Promise<PrepareUploadData> {
  const res = await client.post('/admin/video/prepare-upload', {
    title, videoExt, coverExt,
  });
  return res.data.data;
}

// 保存视频记录 — 直传 COS 成功后通知服务端
export async function saveVideo(
  title: string,
  videoKey: string,
  coverKey: string
): Promise<{ id: number }> {
  const res = await client.post('/admin/video/save', {
    title, videoKey, coverKey,
  });
  return res.data.data;
}

// 直传文件到 COS 预签名 URL
export async function uploadToCos(url: string, file: File): Promise<void> {
  await fetch(url, {
    method: 'PUT',
    body: file,
    headers: {
      'Content-Type': file.type,
    },
  });
}

// 修改视频（标题和/或封面）
export async function updateVideo(
  id: number,
  title?: string,
  coverFile?: File
): Promise<Video> {
  const formData = new FormData();
  if (title) {
    formData.append('title', title);
  }
  if (coverFile) {
    formData.append('coverFile', coverFile);
  }

  const res = await client.put(`/admin/video/${id}`, formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}

// 下架视频
export async function offlineVideo(id: number): Promise<void> {
  await client.post(`/admin/video/${id}/offline`);
}

// 发布视频
export async function publishVideo(id: number): Promise<void> {
  await client.post(`/admin/video/${id}/publish`);
}

// 批量上传结果类型
export interface BatchUploadResult {
  total: number;
  success: number;
  failures: Array<{ line: number; title: string; reason: string }>;
}

// 批量上传
export async function batchUpload(file: File): Promise<BatchUploadResult> {
  const formData = new FormData();
  formData.append('file', file);
  const res = await client.post('/admin/video/batch-upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return res.data.data;
}
