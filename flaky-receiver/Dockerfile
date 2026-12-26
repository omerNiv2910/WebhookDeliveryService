FROM node:22-alpine
WORKDIR /app
COPY server.js .
ENV PORT=9000
EXPOSE 9000
HEALTHCHECK --interval=2s --timeout=2s --retries=15 CMD wget -qO- http://localhost:9000/health || exit 1
CMD ["node", "server.js"]
