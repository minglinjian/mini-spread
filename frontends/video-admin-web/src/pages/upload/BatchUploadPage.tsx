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
} from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import {
  batchUpload,
  prepareUpload,
  uploadToCos,
  saveVideo,
  type BatchUploadResult,
} from '../../api/video';

const { Text, Title } = Typography;
const { Dragger } = Upload;

interface ParsedRow {
  key: number;
  title: string;
  coverPath: string;
  videoPath: string;
}

/** 模式 A 行状态 */
type RowStatus = 'waiting' | 'uploading' | 'success' | 'failed';

interface LocalRow extends ParsedRow {
  status: RowStatus;
  error?: string;
}

/**
 * 解析 CSV 文本（处理双引号包裹的逗号）
 */
function parseCSV(text: string): ParsedRow[] {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line.length > 0)
    .map((line, index) => {
      const parts: string[] = [];
      let current = '';
      let inQuotes = false;
      for (const ch of line) {
        if (ch === '"') {
          inQuotes = !inQuotes;
          continue;
        }
        if (ch === ',' && !inQuotes) {
          parts.push(current.trim());
          current = '';
          continue;
        }
        current += ch;
      }
      parts.push(current.trim());

      return {
        key: index + 1,
        title: parts[0] || '',
        coverPath: parts[1] || '',
        videoPath: parts[2] || '',
      };
    });
}

/** 取文件扩展名（含点） */
function extOf(name: string): string {
  const i = name.lastIndexOf('.');
  return i >= 0 ? name.slice(i) : '';
}

/** 归一化相对路径：反斜杠转正斜杠，去掉 ./ 前缀 */
function normalizePath(p: string): string {
  return p.replace(/\\/g, '/').replace(/^\.\//, '');
}

/** CSV 解析结果表格列 */
const previewColumns: ColumnsType<ParsedRow> = [
  { title: '#', dataIndex: 'key', width: 60 },
  {
    title: '标题',
    dataIndex: 'title',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
  {
    title: '封面路径',
    dataIndex: 'coverPath',
    ellipsis: true,
    render: (val: string) =>
      val ? val : <Text type="danger" italic>(空)</Text>,
  },
  {
    title: '视频路径',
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
  const [localUploading, setLocalUploading] = useState(false);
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
    const map = new Map<string, File>();
    for (const f of Array.from(files)) {
      // webkitRelativePath: 文件相对所选文件夹的路径
      const rel = (f as File & { webkitRelativePath?: string }).webkitRelativePath;
      if (rel) map.set(normalizePath(rel), f);
    }
    setFolderFiles(map);
    message.success(`已加载 ${map.size} 个文件`);
    e.target.value = ''; // 允许重复选择同一文件夹
  };

  const findFile = (path: string): File | undefined => {
    return folderFiles.get(normalizePath(path));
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
    const rows = [...localRows];
    let success = 0;
    const failures: Array<{ title: string; reason: string }> = [];

    for (const row of rows) {
      const coverFile = findFile(row.coverPath);
      const videoFile = findFile(row.videoPath);

      if (!coverFile || !videoFile) {
        row.status = 'failed';
        row.error = `文件未找到: ${!coverFile ? row.coverPath : row.videoPath}`;
        failures.push({ title: row.title, reason: row.error });
        console.error(`[批量上传失败]「${row.title}」: ${row.error}`);
        setLocalRows([...rows]);
        continue;
      }

      const coverExt = extOf(coverFile.name);
      const videoExt = extOf(videoFile.name);
      if (!coverExt || !videoExt) {
        row.status = 'failed';
        row.error = `文件缺少扩展名: ${!coverExt ? coverFile.name : videoFile.name}`;
        failures.push({ title: row.title, reason: row.error });
        console.error(`[批量上传失败]「${row.title}」: ${row.error}`);
        setLocalRows([...rows]);
        continue;
      }

      row.status = 'uploading';
      setLocalRows([...rows]);

      try {
        // ① 获取预签名 URL
        const data = await prepareUpload(row.title, videoExt, coverExt);
        // ② 直传 COS（先封面后视频）
        await uploadToCos(data.coverUploadUrl, coverFile);
        await uploadToCos(data.videoUploadUrl, videoFile);
        // ③ COS 成功后才写 MySQL
        await saveVideo(row.title, data.videoKey, data.coverKey);
        row.status = 'success';
        success++;
      } catch (e) {
        row.status = 'failed';
        row.error = e instanceof Error ? e.message : String(e);
        failures.push({ title: row.title, reason: row.error });
        console.error(`[批量上传失败]「${row.title}」: ${row.error}`);
      }
      setLocalRows([...rows]);
    }

    setLocalUploading(false);
    message.info(`完成：成功 ${success} 条，失败 ${failures.length} 条`);
  };

  // ---------- 模式 A 行状态列 ----------
  const localColumns: ColumnsType<LocalRow> = [
    { title: '#', dataIndex: 'key', width: 50 },
    { title: '标题', dataIndex: 'title', ellipsis: true },
    {
      title: '封面路径',
      dataIndex: 'coverPath',
      ellipsis: true,
      render: (val: string, row) => (
        <Text type={row.status === 'failed' && !findFile(val) ? 'danger' : undefined}>
          {val}
        </Text>
      ),
    },
    {
      title: '视频路径',
      dataIndex: 'videoPath',
      ellipsis: true,
      render: (val: string, row) => (
        <Text type={row.status === 'failed' && !findFile(val) ? 'danger' : undefined}>
          {val}
        </Text>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: RowStatus, row) => {
        switch (status) {
          case 'waiting':
            return <Tag>等待</Tag>;
          case 'uploading':
            return <Tag color="processing">上传中</Tag>;
          case 'success':
            return <Tag color="success">成功</Tag>;
          case 'failed':
            return (
              <Text type="danger" title={row.error}>
                失败
              </Text>
            );
        }
      },
    },
  ];

  return (
    <div>
      <Card title="批量上传视频" style={{ maxWidth: 1000 }}>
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
                    description="CSV 格式：标题,封面相对路径,视频相对路径。例：养生视频,covers/001.jpg,videos/001.mp4。仅 Chrome/Edge 支持文件夹选择。"
                  />

                  <Dragger
                    accept=".csv,text/csv"
                    maxCount={1}
                    beforeUpload={(f) =>
                      parseCsvFile(f, (rows) => {
                        setLocalCsvFile(f);
                        setLocalRows(
                          rows.map((r) => ({ ...r, status: 'waiting' as RowStatus }))
                        );
                      })
                    }
                    onRemove={() => {
                      setLocalCsvFile(null);
                      setLocalRows([]);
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

                  {localRows.length > 0 && (
                    <>
                      <Table
                        columns={localColumns}
                        dataSource={localRows}
                        pagination={false}
                        size="small"
                        scroll={{ y: 300 }}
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
                    description="CSV 格式：标题,封面URL,视频URL。例：养生视频,https://xx.com/covers/001.jpg,https://xx.com/videos/001.mp4"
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
