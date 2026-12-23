"""HTTP with polite spacing, retries, and errors that never contain a URL.

Webhook URLs are secrets, and error text ends up in logs, in the saved state and
in digests, so only the host and status code are ever reported.
"""

import time
from urllib.parse import urlsplit

import httpx

USER_AGENT = "morning-math/0.1"
# arXiv asks for at most one request every three seconds.
HOST_SPACING = {"arxiv.org": 3.0, "rss.arxiv.org": 3.0}
DEFAULT_SPACING = 1.0
RETRIES = 2
MAX_WAIT = 60.0


class RequestFailed(Exception):
    pass


class Http:
    def __init__(self, client: httpx.Client | None = None, sleep=time.sleep):
        self.client = client or httpx.Client(timeout=60, headers={"User-Agent": USER_AGENT})
        self.sleep = sleep
        self.last_request: dict[str, float] = {}

    def get(self, url: str, params: dict | None = None, headers: dict | None = None) -> httpx.Response:
        return self._request("GET", url, params=params, headers=headers, follow_redirects=True)

    def post(self, url: str, payload: dict, params: dict | None = None, timeout: float = 60) -> httpx.Response:
        return self._request("POST", url, params=params, json=payload, timeout=timeout)

    def _request(self, method: str, url: str, **options) -> httpx.Response:
        host = urlsplit(url).hostname or "invalid URL"
        for attempt in range(RETRIES + 1):
            self._space(host)
            try:
                response = self.client.request(method, url, **options)
            except httpx.ConnectError:
                problem, retry = "could not connect", True
            except (httpx.HTTPError, httpx.InvalidURL) as error:
                # A POST that timed out may have been delivered, so it is not repeated.
                problem, retry = type(error).__name__, method == "GET"
            else:
                if response.is_success:
                    return response
                problem = f"HTTP {response.status_code}"
                retry = response.status_code == 429 or (method == "GET" and response.status_code >= 500)
                if response.status_code == 429 and attempt < RETRIES:
                    self.sleep(_retry_after(response))
            if not retry:
                break
            if attempt < RETRIES:
                self.sleep(2.0**attempt)
        # "from None" drops the httpx error, whose text includes the URL.
        raise RequestFailed(f"{host}: {problem}") from None

    def _space(self, host: str) -> None:
        spacing = HOST_SPACING.get(host, DEFAULT_SPACING)
        wait = self.last_request.get(host, float("-inf")) + spacing - time.monotonic()
        if wait > 0:
            self.sleep(wait)
        self.last_request[host] = time.monotonic()


def _retry_after(response: httpx.Response) -> float:
    try:
        return min(float(response.headers["Retry-After"]), MAX_WAIT)
    except (KeyError, ValueError):
        return 5.0
