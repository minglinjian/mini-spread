import { useState } from 'react';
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
} from 'antd';
import { UploadOutlined, InboxOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import { batchUpload, type BatchUploadResult } from '../../api/video';

const { Text, Title } = Typography;
const { Dragger } = Upload;

interface ParsedRow {
  key: number;
  title: string;
  coverPath: string;
  videoPath: string;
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

export default function BatchUploadPage() {
  const [csvFile, setCSVFile] = useState<File | null>(null);
  const [parsedData, setParsedData] = useState<ParsedRow[]>([]);
  const [uploading, setUploading] = useState(false);
  const [resultModalOpen, setResultModalOpen] = useState(false);
  const [result, setResult] = useState<BatchUploadResult | null>(null);

  const handleFileChange = (file: File) => {
    setCSVFile(file);

    const reader = new FileReader();
    reader.onload = (e) => {
      const text = e.target?.result as string;
      const rows = parseCSV(text);
      setParsedData(rows);
    };
    reader.readAsText(file, 'UTF-8');

    return false; // 阻止自动上传
  };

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
    } catch {
      // error handled in interceptor
    } finally {
      setUploading(false);
    }
  };

  const previewColumns: ColumnsType<ParsedRow> = [
    {
      title: '#',
      dataIndex: 'key',
      width: 60,
    },
    {
      title: '标题',
      dataIndex: 'title',
      ellipsis: true,
      render: (val: string) =>
        val ? (
          val
        ) : (
          <Text type="danger" italic>
            (空)
          </Text>
        ),
    },
    {
      title: '封面路径',
      dataIndex: 'coverPath',
      ellipsis: true,
      render: (val: string) =>
        val ? (
          val
        ) : (
          <Text type="danger" italic>
            (空)
          </Text>
        ),
    },
    {
      title: '视频路径',
      dataIndex: 'videoPath',
      ellipsis: true,
      render: (val: string) =>
        val ? (
          val
        ) : (
          <Text type="danger" italic>
            (空)
          </Text>
        ),
    },
  ];

  const failureColumns: ColumnsType<BatchUploadResult['failures'][number]> = [
    {
      title: '行号',
      dataIndex: 'line',
      width: 80,
    },
    {
      title: '标题',
      dataIndex: 'title',
      ellipsis: true,
    },
    {
      title: '失败原因',
      dataIndex: 'reason',
      ellipsis: true,
      render: (val: string) => <Text type="danger">{val}</Text>,
    },
  ];

  return (
    <div>
      <Card title="批量上传视频" style={{ maxWidth: 900 }}>
        <div style={{ marginBottom: 16 }}>
          <Text type="secondary">
            上传 CSV 文件，每行格式：标题,封面路径,视频路径 （逗号分隔，UTF-8
            编码）。标题含逗号时请用双引号包裹。封面和视频路径需为服务器本地可访问的绝对路径。
          </Text>
        </div>

        <div style={{ marginBottom: 24 }}>
          <Dragger
            accept=".csv,text/csv"
            maxCount={1}
            beforeUpload={handleFileChange}
            onRemove={() => {
              setCSVFile(null);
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
            <p className="ant-upload-hint">仅支持 .csv 文件</p>
          </Dragger>
        </div>

        {parsedData.length > 0 && (
          <>
            <Table
              columns={previewColumns}
              dataSource={parsedData}
              pagination={false}
              size="small"
              scroll={{ y: 300 }}
              style={{ marginBottom: 16 }}
              caption={
                <Text strong>
                  预览（共 {parsedData.length} 条）
                </Text>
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
