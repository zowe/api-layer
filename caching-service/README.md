# Caching Service

To support the High Availability of all components within Zowe, components either need to be stateless, or offload the state to a location accessible by all instances of the service, including those which just started. For these services, the Caching Service provides a shared cache.

The Caching Service aims to provide an API which offers the possibility to store, retrieve and delete data associated with keys. The service is used only by internal Zowe applications and is not exposed to the internet. The Caching Service supports a hot-reload scenario in which a client service requests all available service data.

In the single-service (modulith) deployment the Caching Service is part of the `apiml` process and uses Infinispan as its storage.

## Architecture

The API remains the same across the internal storage implementations. The only supported storage backend is Infinispan (clustered, or standalone for a single API ML instance).

![Diagram](cachingServiceStructure.png "Architecture of the service")

## How to use

The Caching Service is dynamically registered in the API Mediation Layer (inside the modulith it is available as the internal `cachingservice` service). It appears in the API Catalog under the tile "Zowe Applications".

There are REST APIs available to create, delete, and update key-value pairs in the cache, as well as APIs to read a specific key-value pair or all key-value pairs in the cache.

## Storage

### Infinispan

Infinispan stores the cached entries (including personal access token revocations) in persistent caches in the caching-service workspace directory. By default it runs clustered with JGroups so that multiple API ML instances share the cache. For a single API ML instance set:

```yaml
caching:
    storage:
        mode: infinispan
        infinispan:
            standalone: true
```

`standalone` disables JGroups discovery/replication and uses local persistent caches only. See `docs/local-configuration.md` for details.
