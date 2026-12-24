# 5. The browser uploads straight to the storage

**Status:** Accepted 2026-03-04. Since 2026-12-23 it is the only way to upload; before, files could also pass through the gateway.

## Context

If files pass through the gateway, it needs bandwidth and an open connection for each of them.

## Decision

The gateway signs an address that is valid for one file for a short time. The browser sends the file there and then confirms the upload.

## Consequences

- The gateway only handles small requests.
- The size is part of the signature: a file that is larger than announced is refused by the storage itself.
- The browser must be able to reach the storage, which therefore needs a public address, CORS rules and its own encryption.
- What is in the file is only checked by the worker, not during the upload.

## What speaks against it

Whoever has the address can use it until it expires, also without a login. A gateway that receives the file could check its content at once.

## What would change our mind

A rule that the storage must not be reachable from outside, or a virus scan that has to come before the file is stored.

Sources: [AWS: presigned URLs](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html),
[AWS: best practices for presigned URLs](https://docs.aws.amazon.com/prescriptive-guidance/latest/presigned-url-best-practices/introduction.html)
