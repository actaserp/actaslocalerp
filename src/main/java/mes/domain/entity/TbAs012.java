package mes.domain.entity;

import java.sql.Timestamp;
import javax.persistence.*;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "tb_as012")
@NoArgsConstructor
@Data
@EqualsAndHashCode(callSuper = false)
public class TbAs012 {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "fileid")
    private Integer fileid; // ID

    @Column(name = "asid", nullable = false)
    private Integer asid; // TB_AS010 FK

    @Column(name = "seq", nullable = false)
    private Integer seq; // 표시/미리보기 순서

    @Column(name = "stored_name", nullable = false)
    private String storedName; // 실제 저장 파일명(UUID.ext)

    @Column(name = "orig_name")
    private String origName; // 업로드 원본 파일명

    @Column(name = "inputdate")
    private Timestamp inputdate; // 입력일자
}
