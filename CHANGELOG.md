0.0.3-beta
- Configure socket timeouts directly on caller-supplied HTTP clients. Timeout overrides on the adapter apply to adapter-managed connections only.
- Create each convenience provider once per role and identity, then reuse it for requests so its STS cache and connections can be reused.
- Default to LENIENT for STS refresh failures while the cached credential is still valid. The convenience factory follows Core's refresh policy. Independent builders can select STRICT explicitly.
- Use Core 0.0.9-beta transport settings and include the adapter artifact and version in requests to PAM and IDaaS.
- Support independent builder transport, configured factory timeouts, and normalized Developer API endpoints.

0.0.2-beta
- Refactor Developer URL construction logic
0.0.1-beta
- Provides adapters for Alibaba Cloud General, OSS, and SLS CredentialsProviders.
