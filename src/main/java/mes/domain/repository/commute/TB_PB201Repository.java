package mes.domain.repository.commute;

import mes.domain.entity.commute.TB_PB201;
import mes.domain.entity.commute.TB_PB201_PK;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TB_PB201Repository extends JpaRepository<TB_PB201, TB_PB201_PK> {

    /**
     * 그 날 그 사람의 근무행 전부. idx 오름차순(일반 → 추가근무).
     *
     * 예전에는 같은 조건으로 {@code Optional} 을 돌려주는 메서드가 있었다. idx 가 키에 들어가
     * 하루에 여러 행이 생길 수 있게 되면서, 추가근무가 있는 날에는 그 메서드가
     * IncorrectResultSizeDataAccessException 으로 터진다. 그래서 목록과
     * 「가장 늦은 행」 두 가지로 나눴다.
     */
    List<TB_PB201> findByIdSpjangcdAndIdWorkymAndIdWorkdayAndIdPersonidOrderByIdIdxAsc(
            String spjangcd, String workym, String workday, Integer personid);

    /**
     * 그 날 그 사람의 가장 늦은 근무행(idx 가 가장 큰 행).
     *
     * 퇴근·중간보고는 "지금 진행 중인 근무" 에 붙어야 하므로 이 행을 본다.
     * 추가근무를 하고 있으면 그 행이, 아니면 일반 근무 행이 나온다.
     */
    Optional<TB_PB201> findTopByIdSpjangcdAndIdWorkymAndIdWorkdayAndIdPersonidOrderByIdIdxDesc(
            String spjangcd, String workym, String workday, Integer personid);

}
