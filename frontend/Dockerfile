# 前端骨架镜像（ENG-007 任务①）
# ★ 多阶段构建：node 阶段 `npm ci` + `vite build`（这就是"能编译"的落点），
#   nginx 阶段托管 dist 静态产物。
#   ★ 依赖联网拉 npm 依赖（首次构建需要网络）。
FROM node:22-alpine AS builder
WORKDIR /build
# ★ 2026-11-30：package-lock.json 已入库 ⇒ 用 `npm ci` 保证可复现构建
#   （此前注释写"没有 lockfile"是历史状态，早已过时）
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:1.27-alpine AS runtime
COPY --from=builder /build/dist /usr/share/nginx/html
# 单页应用回退：任何路径都交给 index.html
RUN printf 'server {\n  listen 80;\n  root /usr/share/nginx/html;\n  index index.html;\n  location /api/ { proxy_pass http://backend:8080; }\n  location / { try_files $uri $uri/ /index.html; }\n}\n' \
    > /etc/nginx/conf.d/default.conf
EXPOSE 80
