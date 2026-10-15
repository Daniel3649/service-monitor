FROM node:24.21.0-alpine AS builder

WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci

COPY . .
RUN npm run build

FROM nginx:1.30.5-alpine

ENV FRONTEND_PORT=80 \
    APP_NAME=service-monitor-frontend \
    APP_VERSION=unknown \
    APP_ENV=unknown \
    POD_NAME=unknown \
    NGINX_ENVSUBST_FILTER="^(FRONTEND_PORT|APP_NAME|APP_VERSION|APP_ENV|POD_NAME)$"

COPY nginx/default.conf /etc/nginx/templates/default.conf.template
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80
