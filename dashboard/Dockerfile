FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.31-alpine-slim
# Security fixes that are newer than the base image
USER root
RUN apk upgrade --no-cache
USER 101
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
# nginx writes these into its configuration when the container starts. With a read-only file system
# /tmp and /etc/nginx/conf.d must be writable
ENV GATEWAY_URL=http://api-gateway:8080
# The login, as the browser sees it
ENV OIDC_AUTHORITY=http://localhost:8180/realms/finops
ENV OIDC_CLIENT_ID=finops-dashboard
# For a public demo: a user who may only read, whose password is the same as the name, and the time
# of the daily reset in UTC, like 03:00. Both are shown to visitors
ENV GUEST_LOGIN="" RESET_AT=""
# One line that names the source of the data, if its licence wants it, and a link (https). Without quotation marks
ENV DATA_SOURCE_NOTE="" DATA_SOURCE_URL=""
# Other servers the browser talks to: Keycloak and the file storage
ENV CONNECT_ORIGINS="http://localhost:8180 http://localhost:9000"
EXPOSE 8080
