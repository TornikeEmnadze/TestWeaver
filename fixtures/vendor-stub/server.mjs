import http from "node:http";

const send = (res, status, data) => {
  res.writeHead(status, { "Content-Type": "application/json" });
  res.end(JSON.stringify(data));
};
http
  .createServer((req, res) => {
    if (req.url === "/health") return send(res, 200, { status: "UP" });
    const isbn = /^\/isbn\/(\d{13})\.json$/.exec(req.url ?? "")?.[1];
    if (isbn === "0000000000001")
      return setTimeout(
        () =>
          send(res, 200, { key: "/books/OLTIMEOUTM", title: "Late response" }),
        3000,
      );
    if (isbn === "0000000000002") return send(res, 404, { error: "not found" });
    if (isbn === "0000000000003") return send(res, 200, { unexpected: true });
    if (isbn === "0000000000004")
      return send(res, 503, { error: "unavailable" });
    if (isbn === "9780140328721")
      return send(res, 200, { key: "/books/OL7353617M", title: "Matilda" });
    return send(res, 404, { error: "not found" });
  })
  .listen(8090, "0.0.0.0");
