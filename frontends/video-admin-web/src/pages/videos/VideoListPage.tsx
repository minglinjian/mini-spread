import { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { Table, Button, Input, Space, Tag, Image, Modal, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { SearchOutlined, PlusOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { listVideos, offlineVideo, publishVideo } from '../../api/video';
import type { Video } from '../../types/video';
import EditVideoModal from './EditVideoModal';

export default function VideoListPage() {
  const navigate = useNavigate();
  const [data, setData] = useState<Video[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [keyword, setKeyword] = useState('');
  const [searchValue, setSearchValue] = useState('');
  const [loading, setLoading] = useState(false);
  const [editModalOpen, setEditModalOpen] = useState(false);
  const [editingVideo, setEditingVideo] = useState<Video | null>(null);

  const fetchData = useCallback(async (p: number, kw: string) => {
    setLoading(true);
    try {
      const res = await listVideos(p, 10, kw || undefined);
      setData(res.records);
      setTotal(res.total);
      setPage(res.page);
    } catch {
      // error handled in interceptor
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchData(1, '');
  }, [fetchData]);

  const handleSearch = () => {
    setKeyword(searchValue);
    fetchData(1, searchValue);
  };

  const handleReset = () => {
    setSearchValue('');
    setKeyword('');
    fetchData(1, '');
  };

  const handlePageChange = (p: number) => {
    fetchData(p, keyword);
  };

  const handleOffline = (video: Video) => {
    Modal.confirm({
      title: '确认下架',
      content: `确定要下架视频「${video.title}」吗？`,
      okText: '确定',
      cancelText: '取消',
      onOk: async () => {
        await offlineVideo(video.id);
        message.success('下架成功');
        fetchData(page, keyword);
      },
    });
  };

  const handlePublish = (video: Video) => {
    Modal.confirm({
      title: '确认发布',
      content: `确定要发布视频「${video.title}」吗？`,
      okText: '确定',
      cancelText: '取消',
      onOk: async () => {
        await publishVideo(video.id);
        message.success('发布成功');
        fetchData(page, keyword);
      },
    });
  };

  const handleEdit = (video: Video) => {
    setEditingVideo(video);
    setEditModalOpen(true);
  };

  const columns: ColumnsType<Video> = [
    {
      title: 'ID',
      dataIndex: 'id',
      width: 80,
    },
    {
      title: '封面',
      dataIndex: 'coverUrl',
      width: 100,
      render: (url: string) => (
        <Image
          src={url}
          width={80}
          height={60}
          style={{ objectFit: 'cover', borderRadius: 4 }}
          fallback="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="
        />
      ),
    },
    {
      title: '标题',
      dataIndex: 'title',
      ellipsis: true,
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 80,
      render: (status: number) =>
        status === 1 ? (
          <Tag color="green">已发布</Tag>
        ) : (
          <Tag color="red">已下架</Tag>
        ),
    },
    {
      title: '上传时间',
      dataIndex: 'createdAt',
      width: 180,
      render: (val: string) => dayjs(val).format('YYYY-MM-DD HH:mm:ss'),
    },
    {
      title: '最后编辑时间',
      dataIndex: 'updatedAt',
      width: 180,
      render: (val: string) => dayjs(val).format('YYYY-MM-DD HH:mm:ss'),
    },
    {
      title: '操作',
      width: 180,
      render: (_: unknown, record: Video) => (
        <Space>
          <Button type="link" size="small" onClick={() => handleEdit(record)}>
            编辑
          </Button>
          {record.status === 1 ? (
            <Button type="link" size="small" danger onClick={() => handleOffline(record)}>
              下架
            </Button>
          ) : (
            <Button type="link" size="small" onClick={() => handlePublish(record)}>
              发布
            </Button>
          )}
        </Space>
      ),
    },
  ];

  return (
    <div>
      <div style={{ marginBottom: 16, display: 'flex', justifyContent: 'space-between' }}>
        <Space>
          <Input
            placeholder="视频ID/标题..."
            value={searchValue}
            onChange={(e) => setSearchValue(e.target.value)}
            onPressEnter={handleSearch}
            style={{ width: 240 }}
            prefix={<SearchOutlined />}
            allowClear
          />
          <Button type="primary" onClick={handleSearch}>
            搜索
          </Button>
          <Button onClick={handleReset}>重置</Button>
        </Space>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => navigate('/videos/upload')}>
          上传视频
        </Button>
      </div>

      <Table
        columns={columns}
        dataSource={data}
        rowKey="id"
        loading={loading}
        pagination={{
          current: page,
          total: total,
          pageSize: 10,
          showSizeChanger: false,
          onChange: handlePageChange,
          showTotal: (t) => `共 ${t} 条`,
        }}
      />

      <EditVideoModal
        open={editModalOpen}
        video={editingVideo}
        onClose={() => setEditModalOpen(false)}
        onSuccess={() => fetchData(page, keyword)}
      />
    </div>
  );
}
