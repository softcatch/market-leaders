import '../shared/table.css'
import './privacy.css'

export function PrivacyPage() {
  return (
    <div className="privacy">
      <div className="head">
        <h1>개인정보처리방침</h1>
      </div>
      <p>
        마켓리더스는 회원 가입이 없고 이름이나 연락처를 묻지 않습니다. 방문할 때 남는 정보와 쓰는 이유는 아래와 같습니다.
      </p>
      <h2>Google에 전달되는 정보</h2>
      <p>어떤 화면과 검색 조건을 많이 쓰는지 알기 위해 Google Analytics를 씁니다. 이때 아래 정보가 Google에 전달됩니다.</p>
      <ul>
        <li>
          방문한 화면의 주소와 바로 전에 본 페이지의 주소. 종목 화면의 주소에는 종목코드가 있습니다. 주소의 물음표(?) 뒤는 빼고
          보냅니다.
        </li>
        <li>조건 검색에서 검색한 조건과 넣은 값. 내 조건에 붙인 이름은 보내지 않습니다.</li>
        <li>방문자를 구분하는 쿠키(이름이 _ga로 시작)의 값</li>
        <li>IP 주소와 브라우저 종류처럼 접속할 때 함께 가는 정보</li>
      </ul>
      <p>Google Analytics의 광고용 신호와 광고 개인화는 꺼 두었습니다.</p>
      <p>글꼴도 Google Fonts에서 받으므로, 이때도 IP 주소 같은 접속 정보가 Google에 전달됩니다.</p>
      <p>
        <a href="https://policies.google.com/technologies/partner-sites?hl=ko">Google이 이 정보를 쓰는 방법</a>
      </p>
      <h2>서버 접속 기록</h2>
      <p>
        오류나 요청이 몰린 원인을 찾기 위해 IP 주소, 접속 시각, 요청한 주소, 처리 결과를 서버에 남깁니다. 요청한 주소에는 종목
        검색창에 넣은 글자와, 관심 화면을 열었을 때 담아 둔 종목의 코드가 들어갑니다.
      </p>
      <p>
        기록은 정해진 용량이 차면 오래된 것부터 지워집니다. IP 주소는 짧은 시간에 너무 많이 오는 요청을 막는 데도 씁니다.
      </p>
      <h2>브라우저에 저장하는 것</h2>
      <p>
        관심 종목, 내 조건, 차트 설정, 표에서 고른 열, 고른 시장, 주도주 화면의 신고가 근접 기준은 쓰고 있는 브라우저에
        저장합니다. 서버에는 계정별로 보관하지 않고, 화면에 보여줄 자료를 불러올 때 필요한 값만 보냅니다.
      </p>
      <p>브라우저에서 이 사이트의 데이터를 지우면 함께 지워집니다.</p>
      <h2>원하지 않을 때</h2>
      <ul>
        <li>
          PC 브라우저에 <a href="https://tools.google.com/dlpage/gaoptout?hl=ko">Google Analytics 차단 부가기능</a>을 설치하면
          방문 통계를 보내지 않습니다.
        </li>
        <li>
          브라우저 설정에서 쿠키를 막거나 지울 수 있습니다. 이 사이트의 쿠키를 막으면 관심 종목 같은 설정도 저장되지 않을 수
          있습니다.
        </li>
      </ul>
      <h2>문의</h2>
      <p>
        <a href="mailto:rldmlgmfma1@gmail.com">rldmlgmfma1@gmail.com</a>으로 메일을 보내 주세요. 보낸 메일 주소와 내용은 답하는
        데만 씁니다.
      </p>
      <p className="dim">시행일: 2027년 1월 2일</p>
    </div>
  )
}
