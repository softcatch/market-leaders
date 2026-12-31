// CloudFront Functions(cloudfront-js-2.0)의 viewer request 함수. 화면과 /api/*에 모두 붙인다. 올리는 방법은 README.md에 있다.
import crypto from 'crypto';

// Authorization 헤더 값 전체의 SHA-256. 올릴 때 채우고, 채운 파일이나 값은 저장소에 올리지 않는다.
const AUTH_SHA256 = '__AUTH_SHA256__';

function handler(event) {
    const request = event.request;
    const auth = request.headers.authorization;

    if (!auth || !auth.value || crypto.createHash('sha256').update(auth.value).digest('hex') !== AUTH_SHA256) {
        return {
            statusCode: 401,
            statusDescription: 'Unauthorized',
            headers: {
                'www-authenticate': { value: 'Basic realm="market-leaders"' },
                'cache-control': { value: 'no-store' },
            },
        };
    }
    // 비밀번호가 S3와 서버로 가지 않게 한다.
    delete request.headers.authorization;

    // 화면 주소로 바로 들어와도 화면이 나오게 한다. 마지막 조각에 점이 있으면 파일로 본다.
    const uri = request.uri;
    if (uri !== '/api' && !uri.startsWith('/api/') && !/\.[^/]*$/.test(uri)) {
        request.uri = '/index.html';
    }
    return request;
}
