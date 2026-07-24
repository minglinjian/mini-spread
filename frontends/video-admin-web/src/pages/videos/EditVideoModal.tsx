import { useState, useEffect } from 'react';
import { Modal, Form, Input, Upload, message } from 'antd';
import { PlusOutlined } from '@ant-design/icons';
import { updateVideo } from '../../api/video';
import type { Video } from '../../types/video';

interface Props {
  open: boolean;
  video: Video | null;
  onClose: () => void;
  onSuccess: () => void;
}

export default function EditVideoModal({ open, video, onClose, onSuccess }: Props) {
  const [form] = Form.useForm();
  const [loading, setLoading] = useState(false);
  const [coverFile, setCoverFile] = useState<File | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string>('');

  useEffect(() => {
    if (open && video) {
      form.setFieldsValue({ title: video.title });
      setPreviewUrl(video.coverUrl);
      setCoverFile(null);
    }
  }, [open, video, form]);

  const handleSubmit = async () => {
    if (!video) return;

    // 验证至少有一个改动
    const title = form.getFieldValue('title');
    if (!title?.trim() && !coverFile) {
      message.warning('请至少修改标题或封面');
      return;
    }

    setLoading(true);
    try {
      const changedTitle = title !== video.title ? title : undefined;
      await updateVideo(video.id, changedTitle, coverFile || undefined);
      message.success('修改成功');
      onSuccess();
      onClose();
    } catch {
      // 错误在拦截器中处理
    } finally {
      setLoading(false);
    }
  };

  const handleCancel = () => {
    form.resetFields();
    setCoverFile(null);
    setPreviewUrl('');
    onClose();
  };

  const beforeUpload = (file: File) => {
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
    const reader = new FileReader();
    reader.onload = (e) => setPreviewUrl(e.target?.result as string);
    reader.readAsDataURL(file);
    return false; // 阻止自动上传
  };

  return (
    <Modal
      title={`编辑视频 #${video?.id ?? ''}`}
      open={open}
      onOk={handleSubmit}
      onCancel={handleCancel}
      confirmLoading={loading}
      okText="保存"
      cancelText="取消"
      destroyOnClose
    >
      <Form form={form} layout="vertical">
        <Form.Item name="title" label="标题">
          <Input placeholder="输入新标题" />
        </Form.Item>
        <Form.Item label="封面">
          <div style={{ marginBottom: 8 }}>
            {previewUrl && (
              <img
                src={previewUrl}
                alt="封面预览"
                style={{ width: 160, height: 120, objectFit: 'cover', borderRadius: 4 }}
              />
            )}
          </div>
          <Upload
            beforeUpload={beforeUpload}
            showUploadList={false}
            accept="image/jpeg,image/png"
            maxCount={1}
          >
            <button type="button" style={{ border: 0, background: 'none', padding: 0, cursor: 'pointer' }}>
              <PlusOutlined /> 选择新封面
            </button>
          </Upload>
        </Form.Item>
      </Form>
    </Modal>
  );
}
