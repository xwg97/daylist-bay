# Multi-stage static Go build -> ~15MB Alpine image with zero CGO
FROM golang:1.24-alpine AS builder
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY *.go ./
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/daylist-sync .

FROM alpine:3.21
RUN apk add --no-cache ca-certificates tzdata && adduser -D -u 10001 daylist
WORKDIR /app
COPY --from=builder /out/daylist-sync /usr/local/bin/daylist-sync
RUN mkdir -p /data && chown -R daylist:daylist /data
USER daylist
ENV DAYLIST_ADDR=":8444" \
    DAYLIST_DB="/data/daylist-sync.db" \
    DAYLIST_ALLOW_REGISTER="true"
VOLUME ["/data"]
EXPOSE 8444
ENTRYPOINT ["/usr/local/bin/daylist-sync"]
