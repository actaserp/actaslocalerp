package mes.app.mobile;

import mes.app.mobile.Service.CommuteLogService;
import mes.domain.model.AjaxResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;

/**
 * 앱 화면의 출퇴근 단계 기록 수신 (버튼 클릭·화면에서 막힘·요청·응답·통신 실패).
 *
 * MobileMainController 와 경로는 같지만 일부러 파일을 따로 뒀다.
 * 출퇴근 처리와 섞이면 진단용 호출이 그쪽 트랜잭션·예외 처리에 얽힌다.
 */
@RestController
@RequestMapping("/api/mobile_main")
public class CommuteLogController {

    @Autowired
    CommuteLogService commuteLogService;

    @PostMapping("/commute_client_log")
    public AjaxResult commuteClientLog(@RequestBody List<Map<String, Object>> traces,
                                       HttpServletRequest request, Authentication auth) {
        AjaxResult result = new AjaxResult();
        result.data = commuteLogService.recordClient(traces, request, auth);
        return result;
    }
}
