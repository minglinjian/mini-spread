import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Form, Input, Upload, Button, message, Card } from 'antd';
import { UploadOutlined } from '@ant-design/icons';
import { uploadVideo } from '../../api/video';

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
    return false; // 阻止自动上传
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

    setLoading(true);
    try {
      await uploadVideo(title.trim(), videoFile, coverFile);
      message.success('上传成功');
      navigate('/videos');
    } catch {
      // error handled in interceptor
    } finally {
      setLoading(false);
    }
  };

  return (
    <Card title="上传视频" style={{ maxWidth: 600 }}>
      <Form form={form} layout="vertical" onFinish={handleSubmit}>
        <Form.Item
          name="title"
          label="标题"
          rules={[{ required: true, message: '请输入视频标题' }]}
        >
          <Input placeholder="输入视频标题" />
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

        <Form.Item>
          <Button type="primary" htmlType="submit" loading={loading} block size="large">
            上传
          </Button>
        </Form.Item>
      </Form>
    </Card>
  );
}
