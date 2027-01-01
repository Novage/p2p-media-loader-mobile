// Keeps a fault of Node's `fetch` from ending the process: nodejs/undici#6143, seen in Node 26.14.
// The core stops an HTTP download when a peer is faster. Some seconds later, `fetch` closes the
// idle HTTP/2 connection, and the stopped download emits an error that no code can catch. It harms
// nothing: the next request opens a new connection. Every other error ends the process, as before.
process.on("uncaughtException", (error: NodeJS.ErrnoException) => {
  if (
    error.code === "UND_ERR_INFO" &&
    error.message === "socket idle timeout"
  ) {
    return;
  }
  console.error(error);
  process.exit(1);
});
