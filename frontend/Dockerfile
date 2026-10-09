FROM node:24.21.0-alpine AS builder

WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci

COPY . .
RUN npm run build

FROM nginx:stable-alpine

ENV FRONTEND_PORT=80 \
    NGINX_ENVSUBST_FILTER=^FRONTEND_PORT$

COPY nginx/default.conf /etc/nginx/templates/default.conf.template
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 80
