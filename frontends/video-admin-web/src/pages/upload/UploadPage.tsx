import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Form, Input, Upload, Button, message, Card } from 'antd';
import { UploadOutlined } from '@ant-design/icons';
import { prepareUpload, saveVideo, uploadToCos } from '../../api/video';

export default function UploadPage() {
  const navigate = useNavigate();
  const [form] = Form.useForm();
  const [loading, setLoading] = useState(false);
  const [videoFile, setVideoFile] = useState<File | null>(null);
  const [coverFile, setCoverFile] = useState<File | null>(null);

  const beforeVideoUpload = (file: File): boolean => {
    const isMP4 = file.type === 'video/mp4';
    if (!isMP4) {
      message.error('只支持 MP4 格式');
      return false;
    }
    const isLt100M = file.size / 1024 / 1024 < 100;
    if (!isLt100M) {
      message.error('视频文件不能超过 100MB');
      return false;
    }
    setVideoFile(file);
    return false;
  };

  const beforeCoverUpload = (file: File): boolean => {
    const isImage = file.type === 'image/jpeg' || file.type === 'image/png';
    if (!isImage) {
      message.error('只支持 JPG/PNG 格式');
      return false;
    }
    const isLt5M = file.size / 1024 / 1024 < 5;
    if (!isLt5M) {
      message.error('封面文件不能超过 5MB');
      return false;
    }
    setCoverFile(file);
    return false;
  };

  const handleSubmit = async () => {
    const title: string = form.getFieldValue('title');
    if (!title?.trim()) {
      message.warning('请输入标题');
      return;
    }
    if (!videoFile) {
      message.warning('请选择视频文件');
      return;
    }
    if (!coverFile) {
      message.warning('请选择封面文件');
      return;
    }

    // cate/keyword/tags 可选，不填时入库空串
    const cate: string = form.getFieldValue('cate') ?? '';
    const keyword: string = form.getFieldValue('keyword') ?? '';
    const tags: string = form.getFieldValue('tags') ?? '';

    setLoading(true);
    try {
      // 1. 获取预签名上传 URL
      const { videoKey, coverKey, videoUploadUrl, coverUploadUrl } =
        await prepareUpload(
          title.trim(),
          getExtension(videoFile.name),
          getExtension(coverFile.name)
        );

      // 2. 直传视频和封面到 COS（并行）
      await Promise.all([
        uploadToCos(videoUploadUrl, videoFile),
        uploadToCos(coverUploadUrl, coverFile),
      ]);

      // 3. 通知服务端保存记录（status 默认 0 未上架）
      await saveVideo(title.trim(), videoKey, coverKey, cate.trim(), keyword.trim(), tags.trim());

      message.success('上传成功，默认未上架，请在列表中审核后发布');
      navigate('/videos');
    } catch (err: any) {
      // Axios 错误由拦截器统一提示，这里只处理 fetch 直传 COS 的错误
      if (!err?.response && err?.message) {
        message.error('COS 上传失败: ' + err.message);
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <Card title="上传视频（直传 COS）" style={{ maxWidth: 600 }}>
      <Form form={form} layout="vertical" onFinish={handleSubmit}>
        <Form.Item
          name="title"
          label="标题"
          rules={[{ required: true, message: '请输入视频标题' }]}
        >
          <Input placeholder="输入视频标题" />
        </Form.Item>

        <Form.Item name="cate" label="分类ID（可选）">
          <Input placeholder="输入分类ID（离线映射）" />
        </Form.Item>

        <Form.Item name="keyword" label="关键词（可选）">
          <Input placeholder="输入关键词，逗号分隔" />
        </Form.Item>

        <Form.Item name="tags" label="标签（可选）">
          <Input placeholder="输入标签，逗号分隔" />
        </Form.Item>

        <Form.Item
          label="封面文件"
          required
          rules={[{ required: true, message: '请选择封面文件' }]}
        >
          <Upload
            beforeUpload={beforeCoverUpload}
            showUploadList={true}
            accept="image/jpeg,image/png"
            maxCount={1}
            onRemove={() => setCoverFile(null)}
          >
            <Button icon={<UploadOutlined />}>选择封面文件 (JPG/PNG, ≤5MB)</Button>
          </Upload>
        </Form.Item>

        <Form.Item
          label="视频文件"
          required
          rules={[{ required: true, message: '请选择视频文件' }]}
        >
          <Upload
            beforeUpload={beforeVideoUpload}
            showUploadList={true}
            accept="video/mp4"
            maxCount={1}
            onRemove={() => setVideoFile(null)}
          >
            <Button icon={<UploadOutlined />}>选择视频文件 (MP4, ≤100MB)</Button>
          </Upload>
        </Form.Item>

        <Form.Item>
          <Button type="primary" htmlType="submit" loading={loading} block size="large">
            上传（直传 COS，不消耗 CVM 带宽）
          </Button>
        </Form.Item>
      </Form>
    </Card>
  );
}

/** 获取文件扩展名，如 ".mp4" */
function getExtension(filename: string): string {
  const dot = filename.lastIndexOf('.');
  return dot >= 0 ? filename.substring(dot) : '';
}
