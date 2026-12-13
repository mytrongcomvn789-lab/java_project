# Web SmartDrone: build React bằng Node, phục vụ bằng nginx.
# nginx chuyển /api (kể cả WebSocket /api/ws) sang backend, nên web gọi API theo đường dẫn tương đối /api
# và không cần biết cổng của backend trên từng máy.

FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VITE_MOBILE_PORT=5174
ENV VITE_MOBILE_PORT=$VITE_MOBILE_PORT
ENV VITE_API_URL=/api
RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
EXPOSE 80
