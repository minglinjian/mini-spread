import { useState, useEffect, useCallback } from 'react';
import { useNavigate } from 'react-router-dom';
import { Table, Button, Input, Select, Space, Tag, Image, Modal, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { SearchOutlined, PlusOutlined, PlayCircleOutlined } from '@ant-design/icons';
import dayjs from 'dayjs';
import { listVideos, offlineVideo, publishVideo } from '../../api/video';
import type { Video } from '../../types/video';
import EditVideoModal from './EditVideoModal';

export default function VideoListPage() {
  const navigate = useNavigate();
  const [data, setData] = useState<Video[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [searchId, setSearchId] = useState<number | undefined>(undefined);
  const [searchTitle, setSearchTitle] = useState('');
  const [cateFilter, setCateFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState<number | undefined>(undefined);
  const [loading, setLoading] = useState(false);
  const [editModalOpen, setEditModalOpen] = useState(false);
  const [editingVideo, setEditingVideo] = useState<Video | null>(null);
  const [videoModalOpen, setVideoModalOpen] = useState(false);
  const [playingVideo, setPlayingVideo] = useState<Video | null>(null);

  const fetchData = useCallback(
    async (p: number, id?: number, tl?: string, ct?: string, st?: number) => {
      setLoading(true);
      try {
        const res = await listVideos(p, 10, id, tl, st, ct);
        setData(res.records);
        setTotal(res.total);
        setPage(res.page);
      } catch {
        // error handled in interceptor
      } finally {
        setLoading(false);
      }
    },
    []
  );

  useEffect(() => {
    fetchData(1, undefined, '', '', undefined);
  }, [fetchData]);

  const handleSearch = () => {
    fetchData(1, searchId, searchTitle, cateFilter, statusFilter);
  };

  const handleReset = () => {
    setSearchId(undefined);
    setSearchTitle('');
    setCateFilter('');
    setStatusFilter(undefined);
    fetchData(1, undefined, '', '', undefined);
  };

  const handleStatusChange = (value: number | undefined) => {
    setStatusFilter(value);
    fetchData(1, searchId, searchTitle, cateFilter, value);
  };

  const handlePageChange = (p: number) => {
    fetchData(p, searchId, searchTitle, cateFilter, statusFilter);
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
        fetchData(page, searchId, searchTitle, cateFilter, statusFilter);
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
        fetchData(page, searchId, searchTitle, cateFilter, statusFilter);
      },
    });
  };

  const handleEdit = (video: Video) => {
    setEditingVideo(video);
    setEditModalOpen(true);
  };

  const handlePlay = (video: Video) => {
    setPlayingVideo(video);
    setVideoModalOpen(true);
  };

  const columns: ColumnsType<Video> = [
    {
      title: 'ID',
      dataIndex: 'id',
      width: 80,
      align: 'center',
    },
    {
      title: '标题',
      dataIndex: 'title',
      width: 200,
      ellipsis: true,
      align: 'center',
    },
    {
      title: '分类',
      dataIndex: 'cate',
      width: 90,
      ellipsis: true,
      align: 'center',
    },
    {
      title: '关键词',
      dataIndex: 'keyword',
      width: 140,
      ellipsis: true,
      align: 'center',
    },
    {
      title: '标签',
      dataIndex: 'tags',
      width: 140,
      ellipsis: true,
      align: 'center',
    },
    {
      title: '封面',
      dataIndex: 'coverUrl',
      width: 120,
      align: 'center',
      render: (url: string, record: Video) => (
        <div
          style={{ position: 'relative', width: 80, height: 60, cursor: 'pointer' }}
          onClick={() => handlePlay(record)}
        >
          <Image
            src={url}
            width={80}
            height={60}
            preview={false}
            loading="lazy"
            style={{ objectFit: 'cover', borderRadius: 4 }}
            fallback="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="
          />
          <PlayCircleOutlined
            style={{
              position: 'absolute',
              top: '50%',
              left: '50%',
              transform: 'translate(-50%, -50%)',
              fontSize: 24,
              color: 'rgba(255,255,255,0.9)',
              filter: 'drop-shadow(0 1px 3px rgba(0,0,0,0.5))',
            }}
          />
        </div>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 80,
      align: 'center',
      render: (status: number) =>
        status === 1 ? (
          <Tag color="green">已发布</Tag>
        ) : (
          <Tag color="orange">未上架</Tag>
        ),
    },
    {
      title: '上传时间',
      dataIndex: 'createdAt',
      width: 180,
      align: 'center',
      render: (val: string) => dayjs(val).format('YYYY-MM-DD HH:mm:ss'),
    },
    {
      title: '最后编辑时间',
      dataIndex: 'updatedAt',
      width: 180,
      align: 'center',
      render: (val: string) => dayjs(val).format('YYYY-MM-DD HH:mm:ss'),
    },
    {
      title: '操作',
      width: 180,
      fixed: 'right',
      align: 'center',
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
      {/* 搜索工具栏：一行排列、垂直居中、窄屏自动换行 */}
      <div
        style={{
          marginBottom: 16,
          display: 'flex',
          flexWrap: 'wrap',
          alignItems: 'center',
          gap: 8,
        }}
      >
        <Input
          placeholder="视频ID"
          value={searchId ?? ''}
          onChange={(e) => {
            const v = e.target.value;
            setSearchId(v ? Number(v) : undefined);
          }}
          onPressEnter={handleSearch}
          style={{ width: 120 }}
          allowClear
        />
        <Input
          placeholder="标题（模糊搜索）"
          value={searchTitle}
          onChange={(e) => setSearchTitle(e.target.value)}
          onPressEnter={handleSearch}
          style={{ width: 200 }}
          prefix={<SearchOutlined />}
          allowClear
        />
        <Input
          placeholder="分类ID（精确匹配）"
          value={cateFilter}
          onChange={(e) => setCateFilter(e.target.value)}
          onPressEnter={handleSearch}
          style={{ width: 160 }}
          allowClear
        />
        <Select
          placeholder="全部状态"
          value={statusFilter}
          onChange={handleStatusChange}
          allowClear
          style={{ width: 120 }}
          options={[
            { value: 1, label: '已发布' },
            { value: 0, label: '未上架' },
          ]}
        />
        <Button type="primary" onClick={handleSearch}>
          搜索
        </Button>
        <Button onClick={handleReset}>重置</Button>
        <Button
          type="primary"
          icon={<PlusOutlined />}
          onClick={() => navigate('/videos/upload')}
          style={{ marginLeft: 'auto' }}
        >
          上传视频
        </Button>
      </div>

      <Table
        columns={columns}
        dataSource={data}
        rowKey="id"
        loading={loading}
        scroll={{ x: 1400 }}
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
        onSuccess={() => fetchData(page, searchId, searchTitle, cateFilter, statusFilter)}
      />

      <Modal
        title={playingVideo ? `播放 — ${playingVideo.title}` : '播放'}
        open={videoModalOpen}
        footer={null}
        width={720}
        onCancel={() => {
          setVideoModalOpen(false);
          setPlayingVideo(null);
        }}
        destroyOnClose
      >
        {playingVideo && (
          <video
            controls
            autoPlay
            preload="metadata"
            poster={playingVideo.coverUrl}
            style={{ width: '100%', maxHeight: 480, borderRadius: 4 }}
            src={playingVideo.videoUrl}
          >
            您的浏览器不支持视频播放
          </video>
        )}
      </Modal>
    </div>
  );
}
