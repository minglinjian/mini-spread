import axios from 'axios';
import { message } from 'antd';

const client = axios.create({
  baseURL: '/api',
  timeout: 30000,
});

// 请求拦截器 — 注入 JWT Token
client.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('token');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// 响应拦截器 — 统一错误处理
client.interceptors.response.use(
  (response) => {
    return response;
  },
  (error) => {
    if (error.response) {
      const { status, data } = error.response;
      if (status === 401) {
        localStorage.removeItem('token');
        // 不在登录页才跳转
        if (window.location.pathname !== '/admin/login') {
          window.location.href = '/admin/login';
        }
        message.error(data?.message || '用户名或密码错误');
      } else {
        const msg = data?.message || '请求失败';
        message.error(msg);
      }
    } else {
      message.error('网络错误，请检查服务是否启动');
    }
    return Promise.reject(error);
  }
);

export default client;
