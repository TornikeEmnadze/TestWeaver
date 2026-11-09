FROM node:22.22.0-alpine
WORKDIR /app
COPY fixtures/vendor-stub/server.mjs ./
USER node
CMD ["node", "server.mjs"]
