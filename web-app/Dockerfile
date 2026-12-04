FROM node:20-alpine AS build
WORKDIR /app
COPY web-app/package.json ./
RUN npm install
COPY web-app/ ./
RUN npm run build

FROM nginx:1.27-alpine
COPY web-app/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
