FROM golang:1.23-alpine AS builder
WORKDIR /src
COPY main.go .
RUN go build -ldflags="-s -w" -o /nier-relay main.go

FROM alpine:3.20
COPY --from=builder /nier-relay /usr/local/bin/nier-relay
EXPOSE 7443 10808
ENTRYPOINT ["/usr/local/bin/nier-relay"]
