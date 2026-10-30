FROM node:24.21.0-alpine

ENV NODE_ENV=production
WORKDIR /app
COPY --chown=node:node package.json ./
COPY --chown=node:node src ./src
USER node
EXPOSE 9500
CMD ["node", "src/main.js"]
