import { useRef, useState } from 'react';
import type { ChangeEvent } from 'react';
import {
  Card,
  Upload,
  Button,
  Table,
  message,
  Modal,
  Tag,
  Space,
  Typography,
  Tabs,
  Alert,
} from 'antd';
import {
  UploadOutlined,
  InboxOutlined,
  FolderOpenOutlined,
  LinkOutlined,
  CopyOutlined,
} from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import {
  batchUpload,
  prepareUpload,
  uploadToCos,
  saveVideo,
  type BatchUploadResult,
} from '../../api/video';
import {
  parseCSV,
  extOf,
  buildFileMap,
  findFile,
  type ParsedRow,
} from './batchUtils';

const { Text, Title } = Typography;
const { Dragger } = Upload;

/** 模式 A 行状态 */
type RowStatus = 'waiting' | 'running' | 'success' | 'failed';

interface LocalRow extends ParsedRow {
  status: RowStatus;
  /** 当前执行步骤（失败时即失败步骤） */
  step: string;
  error?: string;
}

/** 执行步骤常量 */
const STEP = {
  MATCH: '匹配文件',
  PREPARE: '准备签名',
  COVER: '传封面',
  VIDEO: '传视频',
  SAVE: '写库',
  DONE: '完成',
} as const;

/** CSV 预览列（模式 B） */
const previewColumns: ColumnsType<ParsedRow> = [
  { title: '#', dataIndex: 'key', width: 60 },
  {
    title: '标题',
    dataIndex: 'title',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
  { title: '分类', dataIndex: 'cate', ellipsis: true },
  { title: '关键词', dataIndex: 'keyword', ellipsis: true },
  { title: '标签', dataIndex: 'tags', ellipsis: true },
  {
    title: '封面URL',
    dataIndex: 'coverPath',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
  {
    title: '视频URL',
    dataIndex: 'videoPath',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
];

const failureColumns: ColumnsType<BatchUploadResult['failures'][number]> = [
  { title: '行号', dataIndex: 'line', width: 80 },
  { title: '标题', dataIndex: 'title', ellipsis: true },
  {
    title: '失败原因',
    dataIndex: 'reason',
    ellipsis: true,
    render: (val: string) => <Text type="danger">{val}</Text>,
  },
];

const browserSupportsFolder =
  typeof HTMLInputElement !== 'undefined' &&
  'webkitdirectory' in HTMLInputElement.prototype;

export default function BatchUploadPage() {
  // ============ 模式 B：网络地址 CSV ============
  const [csvFile, setCsvFile] = useState<File | null>(null);
  const [parsedData, setParsedData] = useState<ParsedRow[]>([]);
  const [uploading, setUploading] = useState(false);
  const [resultModalOpen, setResultModalOpen] = useState(false);
  const [result, setResult] = useState<BatchUploadResult | null>(null);

  // ============ 模式 A：本地文件夹 + CSV ============
  const [localCsvFile, setLocalCsvFile] = useState<File | null>(null);
  const [localRows, setLocalRows] = useState<LocalRow[]>([]);
  const [folderFiles, setFolderFiles] = useState<Map<string, File>>(new Map());
  const [folderPathSample, setFolderPathSample] = useState<string[]>([]);
  const [localUploading, setLocalUploading] = useState(false);
  const [summary, setSummary] = useState<{ success: number; failed: number } | null>(null);
  const folderInputRef = useRef<HTMLInputElement>(null);

  const parseCsvFile = (file: File, onParsed: (rows: ParsedRow[]) => void) => {
    const reader = new FileReader();
    reader.onload = (e) => {
      onParsed(parseCSV(e.target?.result as string));
    };
    reader.readAsText(file, 'UTF-8');
    return false; // 阻止自动上传
  };

  // ---------- 模式 B 提交 ----------
  const handleSubmit = async () => {
    if (!csvFile) {
      message.warning('请先选择 CSV 文件');
      return;
    }
    if (parsedData.length === 0) {
      message.warning('CSV 文件为空');
      return;
    }

    setUploading(true);
    try {
      const res = await batchUpload(csvFile);
      setResult(res);
      setResultModalOpen(true);
      if (res.failures.length > 0) {
        res.failures.forEach((f) =>
          console.error(`[批量上传失败] 行${f.line}「${f.title}」: ${f.reason}`)
        );
      }
    } catch (e) {
      message.error('批量上传请求失败');
      console.error('[批量上传请求失败]', e);
    } finally {
      setUploading(false);
    }
  };

  // ---------- 模式 A 文件夹选择 ----------
  const handleFolderChange = (e: ChangeEvent<HTMLInputElement>) => {
    const files = e.target.files;
    if (!files) return;
    const map = buildFileMap(files);
    setFolderFiles(map);
    // 打印加载到的路径样例，方便确认选的文件夹层级是否正确
    setFolderPathSample([...map.keys()].slice(0, 5));
    message.success(`已加载 ${map.size} 个文件`);
    e.target.value = ''; // 允许重复选择同一文件夹
  };

  // ---------- 模式 A 提交 ----------
  const handleLocalSubmit = async () => {
    if (localRows.length === 0) {
      message.warning('请先选择 CSV 文件');
      return;
    }
    if (folderFiles.size === 0) {
      message.warning('请先选择包含封面和视频的文件夹');
      return;
    }

    setLocalUploading(true);
    setSummary(null);
    const rows = [...localRows];
    let success = 0;

    for (const row of rows) {
      // ① 匹配文件
      row.step = STEP.MATCH;
      setLocalRows([...rows]);
      const coverFile = findFile(folderFiles, row.coverPath);
      const videoFile = findFile(folderFiles, row.videoPath);

      if (!coverFile || !videoFile) {
        row.status = 'failed';
        row.error = `文件未找到: ${!coverFile ? row.coverPath : row.videoPath}`;
        console.error(`[批量上传失败]「${row.title}」${row.step}失败: ${row.error}`);
        setLocalRows([...rows]);
        continue;
      }

      const coverExt = extOf(coverFile.name);
      const videoExt = extOf(videoFile.name);
      if (!coverExt || !videoExt) {
        row.status = 'failed';
        row.error = `文件缺少扩展名: ${!coverExt ? coverFile.name : videoFile.name}`;
        console.error(`[批量上传失败]「${row.title}」${row.step}失败: ${row.error}`);
        setLocalRows([...rows]);
        continue;
      }

      row.status = 'running';
      setLocalRows([...rows]);

      try {
        // ② 获取预签名 URL
        row.step = STEP.PREPARE;
        setLocalRows([...rows]);
        const data = await prepareUpload(row.title, videoExt, coverExt);

        // ③ 直传 COS（先封面后视频）
        row.step = STEP.COVER;
        setLocalRows([...rows]);
        await uploadToCos(data.coverUploadUrl, coverFile);

        row.step = STEP.VIDEO;
        setLocalRows([...rows]);
        await uploadToCos(data.videoUploadUrl, videoFile);

        // ④ COS 成功后才写 MySQL
        row.step = STEP.SAVE;
        setLocalRows([...rows]);
        await saveVideo(row.title, data.videoKey, data.coverKey, row.cate, row.keyword, row.tags);

        row.step = STEP.DONE;
        row.status = 'success';
        success++;
      } catch (e) {
        row.status = 'failed';
        row.error = e instanceof Error ? e.message : String(e);
        console.error(`[批量上传失败]「${row.title}」${row.step}失败: ${row.error}`);
      }
      setLocalRows([...rows]);
    }

    setLocalUploading(false);
    const failed = rows.length - success;
    setSummary({ success, failed });
    message.info(`完成：成功 ${success} 条，失败 ${failed} 条（新上传视频均为未上架状态）`);
  };

  /** 复制全部失败原因 */
  const copyFailures = async () => {
    const failures = localRows
      .filter((r) => r.status === 'failed')
      .map((r) => `「${r.title}」${r.step}失败: ${r.error}`);
    if (failures.length === 0) {
      message.info('没有失败记录');
      return;
    }
    try {
      await navigator.clipboard.writeText(failures.join('\n'));
      message.success('失败原因已复制到剪贴板');
    } catch {
      message.error('复制失败，请手动选中文本复制');
    }
  };

  // ---------- 模式 A 表格列 ----------
  const localColumns: ColumnsType<LocalRow> = [
    { title: '#', dataIndex: 'key', width: 50 },
    { title: '标题', dataIndex: 'title', ellipsis: true },
    { title: '分类', dataIndex: 'cate', ellipsis: true },
    { title: '关键词', dataIndex: 'keyword', ellipsis: true },
    { title: '标签', dataIndex: 'tags', ellipsis: true },
    {
      title: '封面路径',
      dataIndex: 'coverPath',
      ellipsis: true,
      render: (val: string, row) => (
        <Text type={row.status === 'failed' && !findFile(folderFiles, val) ? 'danger' : undefined}>
          {val}
        </Text>
      ),
    },
    {
      title: '视频路径',
      dataIndex: 'videoPath',
      ellipsis: true,
      render: (val: string, row) => (
        <Text type={row.status === 'failed' && !findFile(folderFiles, val) ? 'danger' : undefined}>
          {val}
        </Text>
      ),
    },
    {
      title: '步骤',
      dataIndex: 'step',
      width: 90,
      render: (step: string) => <Text type="secondary">{step}</Text>,
    },
    {
      title: '结果',
      dataIndex: 'status',
      width: 220,
      render: (status: RowStatus, row) => {
        switch (status) {
          case 'waiting':
            return <Tag>等待</Tag>;
          case 'running':
            return <Tag color="processing">上传中</Tag>;
          case 'success':
            return <Tag color="success">成功</Tag>;
          case 'failed':
            return (
              <Text type="danger" style={{ fontSize: 12 }}>
                {row.error}
              </Text>
            );
        }
      },
    },
  ];

  return (
    <div>
      <Card title="批量上传视频" style={{ maxWidth: 1100 }}>
        <Tabs
          items={[
            {
              key: 'local',
              label: (
                <span>
                  <FolderOpenOutlined /> 本地文件
                </span>
              ),
              children: (
                <div>
                  <Alert
                    type="info"
                    showIcon
                    style={{ marginBottom: 16 }}
                    message="CSV 使用相对路径（相对所选文件夹），前端直传 COS，不经过服务器"
                    description="CSV 格式：标题,分类,关键词,标签,封面相对路径,视频相对路径。例：养生视频,food,养生,食疗,covers/001.jpg,videos/001.mp4。仅 Chrome/Edge 支持文件夹选择。"
                  />

                  <Dragger
                    accept=".csv,text/csv"
                    maxCount={1}
                    beforeUpload={(f) =>
                      parseCsvFile(f, (rows) => {
                        setLocalCsvFile(f);
                        setLocalRows(
                          rows.map((r) => ({
                            ...r,
                            status: 'waiting' as RowStatus,
                            step: '等待',
                          }))
                        );
                      })
                    }
                    onRemove={() => {
                      setLocalCsvFile(null);
                      setLocalRows([]);
                      setSummary(null);
                    }}
                    fileList={
                      localCsvFile
                        ? [
                            {
                              uid: '-1',
                              name: localCsvFile.name,
                              status: 'done',
                            } as never,
                          ]
                        : []
                    }
                  >
                    <p className="ant-upload-drag-icon">
                      <InboxOutlined />
                    </p>
                    <p className="ant-upload-text">点击或拖拽 CSV 文件到此区域</p>
                    <p className="ant-upload-hint">仅支持 .csv 文件，使用相对路径</p>
                  </Dragger>

                  <Space style={{ marginTop: 16, marginBottom: 16 }}>
                    <Button
                      icon={<FolderOpenOutlined />}
                      onClick={() => folderInputRef.current?.click()}
                      disabled={!browserSupportsFolder}
                    >
                      选择文件夹（{folderFiles.size} 个文件）
                    </Button>
                    <input
                      ref={folderInputRef}
                      type="file"
                      style={{ display: 'none' }}
                      // @ts-expect-error webkitdirectory 非标准属性，Chrome/Edge 支持
                      webkitdirectory=""
                      multiple
                      onChange={handleFolderChange}
                    />
                    {!browserSupportsFolder && (
                      <Text type="warning">当前浏览器不支持文件夹选择，请使用 Chrome/Edge</Text>
                    )}
                  </Space>

                  {folderPathSample.length > 0 && (
                    <div
                      style={{
                        marginBottom: 16,
                        background: '#fafafa',
                        border: '1px solid #eee',
                        borderRadius: 4,
                        padding: '8px 12px',
                        fontFamily: 'monospace',
                        fontSize: 12,
                      }}
                    >
                      <Text type="secondary">已加载路径示例（确认层级是否正确）：</Text>
                      {folderPathSample.map((p) => (
                        <div key={p}>{p}</div>
                      ))}
                    </div>
                  )}

                  {localRows.length > 0 && (
                    <>
                      {summary && (
                        <Alert
                          type={summary.failed > 0 ? 'warning' : 'success'}
                          showIcon
                          style={{ marginBottom: 16 }}
                          message={
                            <Space size="large">
                              <span>成功 {summary.success} 条</span>
                              <span>失败 {summary.failed} 条</span>
                              {summary.failed > 0 && (
                                <Button
                                  size="small"
                                  icon={<CopyOutlined />}
                                  onClick={copyFailures}
                                >
                                  复制全部失败原因
                                </Button>
                              )}
                            </Space>
                          }
                        />
                      )}
                      <Table
                        columns={localColumns}
                        dataSource={localRows}
                        pagination={false}
                        size="small"
                        scroll={{ y: 320 }}
                        style={{ marginBottom: 16 }}
                      />
                      <Space style={{ justifyContent: 'flex-end', width: '100%' }}>
                        <Text type="secondary">共 {localRows.length} 条</Text>
                        <Button
                          type="primary"
                          icon={<UploadOutlined />}
                          loading={localUploading}
                          onClick={handleLocalSubmit}
                          size="large"
                        >
                          开始批量上传
                        </Button>
                      </Space>
                    </>
                  )}
                </div>
              ),
            },
            {
              key: 'url',
              label: (
                <span>
                  <LinkOutlined /> 网络地址
                </span>
              ),
              children: (
                <div>
                  <Alert
                    type="info"
                    showIcon
                    style={{ marginBottom: 16 }}
                    message="CSV 使用 HTTP(S) 地址，服务器下载后上传 COS"
                    description="CSV 格式：标题,分类,关键词,标签,封面URL,视频URL。例：养生视频,food,养生,食疗,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4"
                  />

                  <Dragger
                    accept=".csv,text/csv"
                    maxCount={1}
                    beforeUpload={(f) =>
                      parseCsvFile(f, (rows) => {
                        setCsvFile(f);
                        setParsedData(rows);
                      })
                    }
                    onRemove={() => {
                      setCsvFile(null);
                      setParsedData([]);
                    }}
                    fileList={
                      csvFile
                        ? [
                            {
                              uid: '-1',
                              name: csvFile.name,
                              status: 'done',
                            } as never,
                          ]
                        : []
                    }
                  >
                    <p className="ant-upload-drag-icon">
                      <InboxOutlined />
                    </p>
                    <p className="ant-upload-text">点击或拖拽 CSV 文件到此区域</p>
                    <p className="ant-upload-hint">仅支持 .csv 文件，使用 HTTP(S) 地址</p>
                  </Dragger>

                  {parsedData.length > 0 && (
                    <>
                      <Table
                        columns={previewColumns}
                        dataSource={parsedData}
                        pagination={false}
                        size="small"
                        scroll={{ y: 300 }}
                        style={{ marginTop: 16, marginBottom: 16 }}
                        caption={
                          <Text strong>预览（共 {parsedData.length} 条）</Text>
                        }
                      />
                      <Space style={{ justifyContent: 'flex-end', width: '100%' }}>
                        <Text type="secondary">共 {parsedData.length} 条</Text>
                        <Button
                          type="primary"
                          icon={<UploadOutlined />}
                          loading={uploading}
                          onClick={handleSubmit}
                          size="large"
                        >
                          提交批量上传
                        </Button>
                      </Space>
                    </>
                  )}
                </div>
              ),
            },
          ]}
        />
      </Card>

      <Modal
        title="批量上传结果"
        open={resultModalOpen}
        footer={null}
        width={700}
        onCancel={() => setResultModalOpen(false)}
      >
        {result && (
          <div>
            <Space style={{ marginBottom: 16 }} size="large">
              <div>
                <Text type="secondary">总数：</Text>
                <Text strong style={{ fontSize: 18 }}>
                  {result.total}
                </Text>
              </div>
              <div>
                <Tag color="green" style={{ fontSize: 14, padding: '2px 12px' }}>
                  成功 {result.success}
                </Tag>
              </div>
              <div>
                <Tag color="red" style={{ fontSize: 14, padding: '2px 12px' }}>
                  失败 {result.failures.length}
                </Tag>
              </div>
            </Space>
            <div style={{ marginBottom: 16 }}>
              <Text type="secondary">新上传视频均为未上架状态，请在列表中审核后发布</Text>
            </div>

            {result.failures.length > 0 && (
              <>
                <Title level={5}>失败明细</Title>
                <Table
                  columns={failureColumns}
                  dataSource={result.failures.map((f, i) => ({ ...f, key: i }))}
                  size="small"
                  pagination={false}
                  scroll={{ y: 300 }}
                />
              </>
            )}

            {result.failures.length === 0 && result.total > 0 && (
              <div style={{ textAlign: 'center', padding: 24 }}>
                <Text type="success" style={{ fontSize: 16 }}>
                  全部上传成功！
                </Text>
              </div>
            )}
          </div>
        )}
      </Modal>
    </div>
  );
}
