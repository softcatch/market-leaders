// CloudFront Functions(cloudfront-js-2.0)의 viewer request 함수. 화면과 /api/*에 모두 붙인다. 올리는 방법은 README.md에 있다.
function handler(event) {
    const request = event.request;

    // 예전 비밀번호를 기억한 브라우저가 보내는 값이 S3와 서버로 가지 않게 한다.
    delete request.headers.authorization;

    // 화면 주소로 바로 들어와도 화면이 나오게 한다. 마지막 조각에 점이 있으면 파일로 본다.
    const uri = request.uri;
    if (uri !== '/api' && !uri.startsWith('/api/') && !/\.[^/]*$/.test(uri)) {
        request.uri = '/index.html';
    }
    return request;
}
