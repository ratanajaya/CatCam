FROM node:24-bookworm-slim AS build
WORKDIR /app
COPY package*.json tsconfig.json ./
RUN npm ci --ignore-scripts --no-fund --no-audit
COPY src/ ./src/
RUN npm run build

FROM node:24-bookworm-slim
WORKDIR /app
COPY package*.json ./
RUN npm ci --omit=dev --ignore-scripts --no-fund --no-audit
COPY --from=build /app/build/src ./build/src
USER node
CMD ["node", "build/src/server.js"]
