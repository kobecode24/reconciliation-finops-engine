# The addresses below are part of the built files: --build-arg VITE_OIDC_AUTHORITY=https://...
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
ARG VITE_OIDC_AUTHORITY=http://localhost:8180/realms/finops
ENV VITE_OIDC_AUTHORITY=$VITE_OIDC_AUTHORITY
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.31-alpine-slim
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
ENV GATEWAY_URL=http://api-gateway:8080
# Other servers the browser talks to: Keycloak and the file storage
ENV CONNECT_ORIGINS="http://localhost:8180 http://localhost:9000"
EXPOSE 8080
