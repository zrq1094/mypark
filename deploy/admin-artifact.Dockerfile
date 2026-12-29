FROM nginx:alpine
COPY parking-admin/dist-prod/ /usr/share/nginx/html/
