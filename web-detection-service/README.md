# PRIME FACE SEARCH — Google Web Detection proxy

This isolated Cloud Run service forwards user-approved reference images to Google Cloud Vision Web Detection. It does not perform face recognition or identity verification. The Android app performs any optional local SCRFD/AdaFace comparison on returned public image URLs.

## Required Google Cloud setup

1. Create/select a Google Cloud project and enable billing and the Cloud Vision API.
2. Create a runtime service account for Cloud Run and grant it only the permissions needed to invoke Cloud Vision.
3. Create a Secret Manager secret named `prime-face-search-api-token` containing a long random bearer token. Grant the Cloud Run runtime service account `roles/secretmanager.secretAccessor` on this secret.
4. Deploy this directory to Cloud Run with the secret mounted as environment variable `PRIME_API_TOKEN`. Require HTTPS. Do not put service-account JSON, API keys, or bearer tokens in this repository or the APK.
5. Configure the Android app with the HTTPS Cloud Run URL and the bearer token. The app keeps the token in memory only and does not persist it.

Example manual deployment (after authenticating with gcloud and enabling Cloud Run + Vision APIs):

```bash
gcloud run deploy prime-face-search-web-detection \
  --source web-detection-service \
  --region europe-west1 \
  --allow-unauthenticated \
  --set-secrets PRIME_API_TOKEN=prime-face-search-api-token:latest
```

The endpoint itself requires the bearer token. Cloud Run unauthenticated ingress is used only because Android sends this app-level bearer token; protect it as a password and rotate it if exposed.

## Endpoint

- `GET /health`
- `POST /v1/web-detection`
- Header: `Authorization: Bearer <your-token>`
- JSON body: `{"imageBase64":"<base64 JPEG>" }`

Limits: 4 MiB decoded image, 10 requests/minute per caller, up to 60 candidate images and 40 page URLs. Responses are marked `Cache-Control: no-store`. The service logs error codes only, not image data or response payloads.

## Privacy and cost

The reference image is sent to Google Cloud Vision only after the user starts Internet Search. Google Web Detection returns full/partial image matches, visually similar image URLs and pages with matching images; it is not a face-identity search and cannot promise to find different photos of the same person. Cloud Vision Web Detection currently includes the first 1,000 units per month at no charge; usage above that is billed according to the current Google Cloud pricing page. Monitor quotas and billing in Google Cloud.
