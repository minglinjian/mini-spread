import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import { ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { AuthProvider } from './context/AuthContext';
import AuthGuard from './components/AuthGuard';
import AppLayout from './components/AppLayout';
import LoginPage from './pages/login/LoginPage';
import VideoListPage from './pages/videos/VideoListPage';
import UploadPage from './pages/upload/UploadPage';

export default function App() {
  return (
    <ConfigProvider locale={zhCN}>
      <AuthProvider>
        <BrowserRouter>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route element={<AuthGuard />}>
              <Route element={<AppLayout />}>
                <Route path="/" element={<Navigate to="/videos" replace />} />
                <Route path="/videos" element={<VideoListPage />} />
                <Route path="/videos/upload" element={<UploadPage />} />
              </Route>
            </Route>
          </Routes>
        </BrowserRouter>
      </AuthProvider>
    </ConfigProvider>
  );
}
