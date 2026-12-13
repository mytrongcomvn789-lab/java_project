# App mobile Flutter chạy bản web: build bằng Flutter, phục vụ bằng nginx.
# API gọi theo đường dẫn tương đối /api, nginx chuyển sang backend nên không phụ thuộc cổng từng máy.
FROM ghcr.io/cirruslabs/flutter:stable AS build
WORKDIR /src
COPY pubspec.yaml pubspec.lock ./
RUN flutter pub get
COPY . .
RUN flutter build web --release --dart-define=API_BASE_URL=/api

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/build/web /usr/share/nginx/html
EXPOSE 80
