package mes.domain.entity.commute;

import lombok.*;

import javax.persistence.Column;
import javax.persistence.Embeddable;
import java.io.Serializable;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Embeddable
public class TB_PB201_PK implements Serializable {
    @Column(name = "spjangcd", length = 2)
    private String spjangcd;

    @Column(name = "workym", length = 6)
    private String workym;

    @Column(name = "workday", length = 2)
    private String workday;

    @Column(name = "personid")
    private Integer personid;

    /**
     * 같은 날 여러 근무행 구분. 1 = 일반 근무, 2 이상 = 퇴근 후 추가근무.
     *
     * 예전에는 키가 네 컬럼이라 하루 한 행뿐이었다. 그래서
     *   · 퇴근 후 다시 출근하면 기존 행을 덮어쓸 수밖에 없었고,
     *   · 일별근태 화면이 행을 구분하지 못해 삭제가 그 날짜·사원의 행을 통째로 지웠다.
     */
    @Column(name = "idx")
    private Integer idx;

    /**
     * 일반 근무 행(idx = 1)을 가리키는 키.
     *
     * idx 를 키에 넣기 전의 호출부가 네 인자로 PK 를 만든다. 그 자리는 모두
     * "그 날의 그 사람 행" 을 뜻했고 하루 한 행뿐이었으니 idx = 1 이 맞다.
     */
    public TB_PB201_PK(String spjangcd, String workym, String workday, Integer personid) {
        this(spjangcd, workym, workday, personid, 1);
    }
}
