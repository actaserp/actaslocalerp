package mes.domain.repository;

import java.util.List;

import mes.domain.entity.TbAs012;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TbAs012Repository extends JpaRepository<TbAs012, Integer> {

    List<TbAs012> findByAsidOrderBySeqAsc(Integer asid);

    void deleteByAsid(Integer asid);
}
